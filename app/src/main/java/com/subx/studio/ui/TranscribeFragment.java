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
import com.subx.studio.core.SubXForegroundService;
import com.subx.studio.core.SubtitleExporter;
import com.subx.studio.model.SubXSession;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.AudioDecoder;
import com.subx.studio.transcribe.EngineHolder;
import com.subx.studio.transcribe.GroqWhisperClient;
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
                StringBuilder sb = new StringBuilder("คิวงานทั้งหมด " + uris.size() + " ไฟล์:\n");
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

        setupSpinner(spTrack, new String[]{"Track 1 (Default)", "Track 2", "Track 3"});
        setupSpinner(spEngine, new String[]{"Groq Whisper v3 Turbo (แนะนำ/รองรับไทย)", "SenseVoice-CJK (ออฟไลน์)"});
        setupSpinner(spLang, new String[]{"auto", "th", "en", "zh", "ja", "ko"});

        v.findViewById(R.id.btnPickFile).setOnClickListener(btn ->
                multiPicker.launch(new String[]{"video/*", "audio/*", "application/x-subrip", "*/*"}));

        v.findViewById(R.id.btnExtractSub).setOnClickListener(btn -> startBatch(spEngine, spLang, false));
        v.findViewById(R.id.btnStartJob).setOnClickListener(btn -> startBatch(spEngine, spLang, true));

        v.findViewById(R.id.btnPauseJob).setOnClickListener(btn -> {
            cancelled.set(true);
            updateStatus("กำลังหยุดชั่วคราว (บันทึกจุดค้างไว้แล้ว)...", -1);
        });

        v.findViewById(R.id.btnCancelJob).setOnClickListener(btn -> {
            cancelled.set(true);
            SubXForegroundService.stop(requireContext());
            updateStatus("ยกเลิกคิวงานแล้ว", 0);
        });

        refreshHistory();
        return v;
    }

    private void setupSpinner(Spinner sp, String[] items) {
        if (sp == null) return;
        ArrayAdapter<String> ad = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
    }

    private void startBatch(Spinner spEngine, Spinner spLang, boolean doTranslate) {
        if (queueUris.isEmpty()) {
            Toast.makeText(requireContext(), "กรุณาเลือกไฟล์ก่อนครับ", Toast.LENGTH_SHORT).show();
            return;
        }
        if (running.getAndSet(true)) {
            Toast.makeText(requireContext(), "กำลังทำงานอยู่แล้ว", Toast.LENGTH_SHORT).show();
            return;
        }
        cancelled.set(false);
        final boolean useGroq = spEngine == null || spEngine.getSelectedItemPosition() == 0;
        final String lang = spLang != null && spLang.getSelectedItem() != null ? spLang.getSelectedItem().toString() : "auto";
        final Context appCtx = requireContext().getApplicationContext();
        final List<Uri> uris = new ArrayList<>(queueUris);
        final List<String> names = new ArrayList<>(queueNames);

        SubXForegroundService.start(appCtx, "เริ่มต้นประมวลผล " + uris.size() + " ไฟล์...");
        exec.execute(() -> {
            PrefsManager prefs = new PrefsManager(appCtx);
            JobDatabaseHelper db = new JobDatabaseHelper(appCtx);
            int completed = 0;
            try {
                for (int i = 0; i < uris.size(); i++) {
                    if (cancelled.get()) break;
                    Uri uri = uris.get(i);
                    String name = names.get(i);
                    String prefix = "[" + (i + 1) + "/" + uris.size() + "] " + name + ": ";
                    List<SubtitleCue> cues = new ArrayList<>();

                    if (name.toLowerCase().endsWith(".srt")) {
                        updateBoth(appCtx, 15, prefix + "กำลังอ่านไฟล์ SRT...");
                        try (InputStream is = appCtx.getContentResolver().openInputStream(uri)) {
                            int seq = 0;
                            for (SrtFile.Cue c : SrtFile.parse(is)) {
                                cues.add(new SubtitleCue(++seq, c.startMs, c.endMs, c.text, ""));
                            }
                        }
                    } else if (useGroq) {
                        updateBoth(appCtx, 20, prefix + "กำลังถอดเสียงด้วย Groq Whisper...");
                        cues = GroqWhisperClient.transcribe(appCtx, uri, lang, prefs, cancelled,
                                (chunk, count) -> updateBoth(appCtx, 35, prefix + "ถอดเสียงช่วงที่ " + chunk + " (" + count + " บรรทัด)"));
                    } else {
                        updateBoth(appCtx, 20, prefix + "กำลังถอดเสียงด้วย SenseVoice...");
                        ModelManager mm = new ModelManager(appCtx);
                        if (!mm.isReady()) {
                            ModelManager.Cb dlCb = new ModelManager.Cb() {
                                @Override public void onProgress(float r, String note) { updateBoth(appCtx, 10, "โหลดโมเดล: " + note); }
                                @Override public boolean isCancelled() { return cancelled.get(); }
                            };
                            try { mm.downloadAll(false, dlCb); } catch (Exception e) { if (cancelled.get()) throw e; mm.downloadAll(true, dlCb); }
                        }
                        mm.extractVadFromAssets();
                        SenseVoiceEngine eng = EngineHolder.asr(appCtx, mm, Math.max(1, prefs.getCpuThreads()), lang);
                        final List<SubtitleCue> svOut = new ArrayList<>();
                        final int[] seq = {0};
                        AudioDecoder.decodeStream(appCtx, uri, 60, (pcm, startSample) -> {
                            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
                            for (SenseVoiceEngine.Segment seg : eng.feed(pcm)) {
                                if (seg.text != null && !seg.text.trim().isEmpty()) svOut.add(new SubtitleCue(++seq[0], seg.startMs, seg.endMs, seg.text.trim(), ""));
                            }
                            updateBoth(appCtx, 40, prefix + "SenseVoice " + eng.fedSeconds() + " วิ (" + svOut.size() + " บรรทัด)");
                        });
                        for (SenseVoiceEngine.Segment seg : eng.finish()) {
                            if (seg.text != null && !seg.text.trim().isEmpty()) svOut.add(new SubtitleCue(++seq[0], seg.startMs, seg.endMs, seg.text.trim(), ""));
                        }
                        cues = svOut;
                    }

                    if (cancelled.get()) break;
                    if (doTranslate && !cues.isEmpty()) {
                        updateBoth(appCtx, 65, prefix + "กำลังแปลภาษาไทย...");
                        BatchTranslator.translateAll(appCtx, name, prefs, cues, cancelled, (done, total, resumed) -> {
                            int pct = 65 + (int) ((done * 25.0) / Math.max(1, total));
                            String note = resumed > 0 ? " (ต่อจากเดิม " + resumed + ")" : "";
                            updateBoth(appCtx, pct, prefix + "แปลแล้ว " + done + "/" + total + note);
                        });
                    }

                    if (cancelled.get()) break;
                    updateBoth(appCtx, 95, prefix + "กำลังบันทึกไฟล์ SRT...");
                    SubXSession.CUES.clear();
                    SubXSession.CUES.addAll(cues);
                    SubXSession.SOURCE_NAME = name.replaceAll("\\.[^.]+$", "");
                    String outSrt = SubtitleExporter.export(cues, SubtitleExporter.Format.SRT,
                            doTranslate ? SubtitleExporter.Mode.DUAL : SubtitleExporter.Mode.ORIGINAL, null);
                    AutoSaver.saveSrt(appCtx, name, outSrt);
                    db.upsertJob(name, "fp_" + System.currentTimeMillis(), useGroq ? "Groq" : "SenseVoice", 100, "DONE");
                    completed++;
                }
                String finalMsg = cancelled.get()
                        ? "หยุดคิวชั่วคราว (สำเร็จ " + completed + "/" + uris.size() + " ไฟล์)"
                        : "เสร็จสมบูรณ์ทั้งหมด " + completed + " ไฟล์!";
                updateStatus(finalMsg, cancelled.get() ? 50 : 100);
            } catch (Exception e) {
                updateStatus("ข้อผิดพลาด: " + e.getMessage(), 0);
            } finally {
                running.set(false);
                SubXForegroundService.stop(appCtx);
                if (getActivity() != null) getActivity().runOnUiThread(this::refreshHistory);
            }
        });
    }

    private void updateBoth(Context ctx, int pct, String msg) {
        SubXForegroundService.update(ctx, pct, msg);
        updateStatus(msg, pct);
    }

    private void updateStatus(String msg, int pct) {
        if (getActivity() == null) return;
        getActivity().runOnUiThread(() -> {
            if (tvPipelineStage != null) tvPipelineStage.setText(msg);
            if (progressPipeline != null && pct >= 0) progressPipeline.setProgress(pct);
        });
    }

    private void refreshHistory() {
        if (tvJobHistorySummary == null || getContext() == null) return;
        try {
            JobDatabaseHelper db = new JobDatabaseHelper(requireContext());
            tvJobHistorySummary.setText("ประวัติงานที่บันทึกแล้ว: " + db.getJobCount() + " รายการ");
        } catch (Exception ignored) {}
    }

    private String queryFileName(Uri uri) {
        String res = "media_file";
        try (Cursor c = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) res = c.getString(idx);
            }
        } catch (Exception ignored) {}
        return res;
    }
}
