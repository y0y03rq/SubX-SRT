package com.subx.studio.ui;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.AutoSaver;
import com.subx.studio.core.BatchTranslator;
import com.subx.studio.core.JobDatabaseHelper;
import com.subx.studio.core.PrefsManager;
import com.subx.studio.core.SubtitleExporter;
import com.subx.studio.model.SubXSession;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.AudioDecoder;
import com.subx.studio.transcribe.EngineHolder;
import com.subx.studio.transcribe.ModelManager;
import com.subx.studio.transcribe.SenseVoiceEngine;
import com.subx.studio.transcribe.SrtFile;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class TranscribeFragment extends Fragment {
    private TextView tvSelectedFile, tvPipelineStage, tvJobHistorySummary;
    private ProgressBar progressPipeline;
    private final List<Uri> queueUris = new ArrayList<>();
    private final List<String> queueNames = new ArrayList<>();
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final ActivityResultLauncher<String[]> multiPicker =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (uris == null || uris.isEmpty()) return;
                queueUris.clear();
                queueNames.clear();
                StringBuilder sb = new StringBuilder("คิวงานทั้งหมด " + uris.size() + " ไฟล์ (ทำทีละไฟล์):\n");
                for (int i = 0; i < uris.size(); i++) {
                    Uri u = uris.get(i);
                    String name = queryFileName(u);
                    queueUris.add(u);
                    queueNames.add(name);
                    if (i < 5) sb.append("• ").append(name).append("\n");
                }
                if (uris.size() > 5) sb.append("... และอีก ").append(uris.size() - 5).append(" ไฟล์");
                tvSelectedFile.setText(sb.toString().trim());
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_transcribe, container, false);
        tvSelectedFile = v.findViewById(R.id.tvSelectedFile);
        tvPipelineStage = v.findViewById(R.id.tvPipelineStage);
        tvJobHistorySummary = v.findViewById(R.id.tvJobHistorySummary);
        progressPipeline = v.findViewById(R.id.progressPipeline);

        Spinner spTrack = v.findViewById(R.id.spTrackPicker);
        Spinner spEngine = v.findViewById(R.id.spEngine);
        Spinner spLang = v.findViewById(R.id.spSourceLang);

        spTrack.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Track 1: Audio (Auto)", "Track 2: Audio (Secondary)"}));
        spEngine.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"SenseVoice-CJK (Offline Fast)", "Whisper Base/Small (Offline)", "Groq Whisper API (Cloud)"}));
        spLang.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Auto Detect", "JA (Japanese)", "ZH (Chinese)", "EN (English)", "KO (Korean)", "TH (Thai)"}));

        JobDatabaseHelper db = new JobDatabaseHelper(requireContext());
        tvJobHistorySummary.setText("งานที่บันทึกใน SQLite Cache: " + db.getJobCount() + " รายการ");

        v.findViewById(R.id.btnPickFile).setOnClickListener(btn ->
                multiPicker.launch(new String[]{"video/*", "audio/*", "text/*", "application/x-subrip", "*/*"}));

        v.findViewById(R.id.btnExtractSub).setOnClickListener(btn ->
                Toast.makeText(requireContext(), "แตะเลือกไฟล์ด้านบนแล้วกดเลือก MP4/MP3/SRT พร้อมกันหลายไฟล์ได้เลยครับ", Toast.LENGTH_SHORT).show());

        v.findViewById(R.id.btnStartJob).setOnClickListener(btn -> {
            if (queueUris.isEmpty()) {
                Toast.makeText(requireContext(), "กรุณาเลือกไฟล์ MP4, MP3 หรือ SRT อย่างน้อย 1 ไฟล์ครับ", Toast.LENGTH_SHORT).show();
                return;
            }
            if (running.getAndSet(true)) {
                Toast.makeText(requireContext(), "กำลังประมวลผลคิวอยู่ครับ", Toast.LENGTH_SHORT).show();
                return;
            }
            cancelled.set(false);
            String lang = mapLang(spLang.getSelectedItemPosition());
            String engineName = spEngine.getSelectedItem().toString();
            List<Uri> urisCopy = new ArrayList<>(queueUris);
            List<String> namesCopy = new ArrayList<>(queueNames);
            exec.execute(() -> runQueue(db, urisCopy, namesCopy, engineName, lang));
        });

        v.findViewById(R.id.btnPauseJob).setOnClickListener(btn ->
                tvPipelineStage.setText("ระบบจะเซฟแต่ละไฟล์ลง Download/SubXStudio ทันทีที่เสร็จ"));

        v.findViewById(R.id.btnCancelJob).setOnClickListener(btn -> {
            cancelled.set(true);
            tvPipelineStage.setText("กำลังยกเลิกคิวงาน...");
        });
        return v;
    }

    private void runQueue(JobDatabaseHelper db, List<Uri> uris, List<String> names, String engineName, String lang) {
        Context ctx = requireContext().getApplicationContext();
        PrefsManager prefs = new PrefsManager(ctx);
        int total = uris.size();
        int doneOk = 0;
        boolean modelPrepared = false;
        ModelManager mm = new ModelManager(ctx);
        SenseVoiceEngine svEngine = null;

        try {
            for (int idx = 0; idx < total; idx++) {
                if (cancelled.get()) break;
                Uri uri = uris.get(idx);
                String name = names.get(idx);
                String prefix = "[" + (idx + 1) + "/" + total + "] " + name + " — ";
                String fp = "fp_" + System.currentTimeMillis() + "_" + idx;
                db.upsertJob(name, fp, engineName, 5, "RUNNING");

                try {
                    List<SubtitleCue> cues = new ArrayList<>();
                    if (name.toLowerCase().endsWith(".srt")) {
                        ui(15, prefix + "กำลังอ่านไฟล์ .srt...");
                        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                            int seq = 0;
                            for (SrtFile.Cue c : SrtFile.parse(in)) {
                                cues.add(new SubtitleCue(++seq, c.startMs, c.endMs, c.text, ""));
                            }
                        }
                    } else {
                        if (!modelPrepared) {
                            if (!mm.isReady()) {
                                ui(5, prefix + "กำลังโหลดโมเดล SenseVoice (~239MB ครั้งแรก)...");
                                ModelManager.Cb cb = new ModelManager.Cb() {
                                    @Override public void onProgress(float r, String note) {
                                        int p = r >= 0 && r <= 1f ? Math.max(5, (int) (r * 35)) : 15;
                                        ui(p, "ดาวน์โหลดโมเดล: " + note);
                                    }
                                    @Override public boolean isCancelled() { return cancelled.get(); }
                                };
                                try { mm.downloadAll(false, cb); }
                                catch (Exception e) {
                                    if (cancelled.get()) throw e;
                                    ui(10, "สลับไปโหลดจาก Mirror...");
                                    mm.downloadAll(true, cb);
                                }
                            }
                            mm.extractVadFromAssets();
                            ui(40, prefix + "กำลังเตรียม SenseVoice + Silero VAD...");
                            int threads = Math.max(1, prefs.getCpuThreads());
                            svEngine = EngineHolder.asr(ctx, mm, threads, lang);
                            modelPrepared = true;
                        }
                        if (cancelled.get()) break;

                        final SenseVoiceEngine eng = svEngine;
                        final int[] seq = {0};
                        ui(45, prefix + "กำลังถอดเสียง...");
                        AudioDecoder.decodeStream(ctx, uri, 60, (pcm, startSample) -> {
                            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
                            for (SenseVoiceEngine.Segment s : eng.feed(pcm)) {
                                if (s.text != null && !s.text.trim().isEmpty()) {
                                    cues.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                                }
                            }
                            int pct = Math.min(75, 45 + (int) (30 * (1.0 - Math.exp(-eng.fedSeconds() / 240.0))));
                            ui(pct, prefix + "ถอดเสียงแล้ว " + eng.fedSeconds() + " วิ (" + cues.size() + " ประโยค)");
                        });
                        for (SenseVoiceEngine.Segment s : eng.finish()) {
                            if (s.text != null && !s.text.trim().isEmpty()) {
                                cues.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                            }
                        }
                    }

                    boolean translated = false;
                    if (!cancelled.get() && !cues.isEmpty() && !BatchTranslator.parseKeys(prefs.getProviderApiKeys(prefs.getActiveProvider())).isEmpty()) {
                        ui(78, prefix + "กำลังแปลเป็นภาษาไทย (" + cues.size() + " ประโยค)...");
                        translated = BatchTranslator.translateAll(prefs, cues, cancelled, (d, t) -> {
                            int p = 78 + (int) (20.0 * d / Math.max(1, t));
                            ui(p, prefix + "แปลไทยแล้ว " + d + "/" + t + " ประโยค");
                        });
                    }

                    String outSrt = SubtitleExporter.export(
                            cues,
                            SubtitleExporter.Format.SRT,
                            translated ? SubtitleExporter.Mode.DUAL : SubtitleExporter.Mode.ORIGINAL,
                            null
                    );
                    String savedAt = AutoSaver.saveSrt(ctx, name, outSrt);

                    SubXSession.CUES.clear();
                    SubXSession.CUES.addAll(cues);
                    SubXSession.SOURCE_NAME = name.replaceAll("\\.[^.]+$", "");
                    db.upsertJob(name, fp, engineName, 100, "DONE");
                    doneOk++;
                    ui(100, prefix + "เสร็จแล้ว! บันทึกที่ " + savedAt);
                } catch (Throwable fileErr) {
                    db.upsertJob(name, fp, engineName, 0, "ERROR");
                    ui(0, prefix + "ข้ามไฟล์นี้ (ผิดพลาด: " + fileErr.getMessage() + ")");
                    if (cancelled.get()) break;
                }
            }
            EngineHolder.hintGc();
            ui(100, "จบคิวทั้งหมด! สำเร็จ " + doneOk + "/" + total + " ไฟล์ (บันทึกใน Download/SubXStudio/)");
        } finally {
            running.set(false);
        }
    }

    private String queryFileName(Uri uri) {
        try (Cursor c = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg.substring(seg.lastIndexOf('/') + 1) : "file";
    }

    private void ui(int pct, String msg) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            progressPipeline.setProgress(pct);
            tvPipelineStage.setText(msg);
            JobDatabaseHelper db = new JobDatabaseHelper(requireContext());
            tvJobHistorySummary.setText("งานที่บันทึกใน SQLite Cache: " + db.getJobCount() + " รายการ");
        });
    }

    private String mapLang(int pos) {
        switch (pos) {
            case 1: return "ja";
            case 2: return "zh";
            case 3: return "en";
            case 4: return "ko";
            default: return "auto";
        }
    }
}
