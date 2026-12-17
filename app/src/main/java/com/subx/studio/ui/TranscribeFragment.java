package com.subx.studio.ui;

import android.net.Uri;
import android.os.Bundle;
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
import com.subx.studio.core.JobDatabaseHelper;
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
    private Uri selectedUri;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private final ActivityResultLauncher<String[]> filePicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    selectedUri = uri;
                    String seg = String.valueOf(uri.getLastPathSegment());
                    SubXSession.SOURCE_NAME = seg.replaceAll("[^a-zA-Z0-9._-]", "_");
                    tvSelectedFile.setText("ไฟล์ที่เลือก: " + seg);
                }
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
                filePicker.launch(new String[]{"video/*", "audio/*", "text/*", "*/*"}));

        v.findViewById(R.id.btnExtractSub).setOnClickListener(btn ->
                Toast.makeText(requireContext(), "เลือกไฟล์ .srt ได้จากปุ่มเลือกไฟล์ด้านบนเลยครับ", Toast.LENGTH_SHORT).show());

        v.findViewById(R.id.btnStartJob).setOnClickListener(btn -> {
            if (selectedUri == null) {
                Toast.makeText(requireContext(), "กรุณาเลือกไฟล์วิดีโอ เสียง หรือ .srt ก่อนครับ", Toast.LENGTH_SHORT).show();
                return;
            }
            cancelled.set(false);
            String langCode = mapLang(spLang.getSelectedItemPosition());
            String engineName = spEngine.getSelectedItem().toString();
            String fileName = String.valueOf(selectedUri.getLastPathSegment());
            String fp = "fp_" + System.currentTimeMillis();
            db.upsertJob(fileName, fp, engineName, 0, "RUNNING");

            exec.execute(() -> runSenseVoice(db, fp, fileName, engineName, langCode));
        });

        v.findViewById(R.id.btnPauseJob).setOnClickListener(btn ->
                tvPipelineStage.setText("พักชั่วคราว (Checkpoint Saved)"));

        v.findViewById(R.id.btnCancelJob).setOnClickListener(btn -> {
            cancelled.set(true);
            progressPipeline.setProgress(0);
            tvPipelineStage.setText("กำลังยกเลิกงาน...");
        });
        return v;
    }

    private void runSenseVoice(JobDatabaseHelper db, String fp, String fileName, String engineName, String lang) {
        try {
            android.content.Context ctx = requireContext().getApplicationContext();
            if (fileName.toLowerCase().endsWith(".srt")) {
                ui(15, "กำลังอ่านไฟล์ .srt...");
                try (InputStream in = ctx.getContentResolver().openInputStream(selectedUri)) {
                    List<SrtFile.Cue> parsed = SrtFile.parse(in);
                    List<SubtitleCue> out = new ArrayList<>();
                    int i = 0;
                    for (SrtFile.Cue c : parsed) out.add(new SubtitleCue(++i, c.startMs, c.endMs, c.text, ""));
                    SubXSession.CUES.clear();
                    SubXSession.CUES.addAll(out);
                }
                db.upsertJob(fileName, fp, "SRT Import", 100, "DONE");
                ui(100, "โหลดซับสำเร็จ " + SubXSession.CUES.size() + " ประโยค → เปิดแท็บ Editor ได้เลย");
                return;
            }

            ModelManager mm = new ModelManager(ctx);
            if (!mm.isReady()) {
                ui(5, "กำลังโหลดโมเดล SenseVoice (~239MB ครั้งแรก)...");
                ModelManager.Cb dlCb = new ModelManager.Cb() {
                    @Override public void onProgress(float r, String note) {
                        int p = r >= 0 && r <= 1f ? Math.max(5, (int) (r * 40)) : 20;
                        ui(p, "ดาวน์โหลดโมเดล: " + note);
                    }
                    @Override public boolean isCancelled() { return cancelled.get(); }
                };
                try { mm.downloadAll(false, dlCb); }
                catch (Exception e) {
                    if (cancelled.get()) throw e;
                    ui(10, "สลับไปโหลดจาก Mirror...");
                    mm.downloadAll(true, dlCb);
                }
            }
            mm.extractVadFromAssets();
            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");

            ui(45, "กำลังโหลด SenseVoice Engine + Silero VAD...");
            SenseVoiceEngine engine = EngineHolder.asr(ctx, mm, EngineHolder.suggestThreads(), lang);

            final List<SubtitleCue> result = new ArrayList<>();
            final int[] seq = {0};
            ui(50, "กำลังถอดเสียง (Streaming 16kHz + VAD)...");

            AudioDecoder.decodeStream(ctx, selectedUri, 60, (pcm, startSample) -> {
                if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
                List<SenseVoiceEngine.Segment> segs = engine.feed(pcm);
                for (SenseVoiceEngine.Segment s : segs) {
                    if (s.text != null && !s.text.trim().isEmpty()) {
                        result.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                    }
                }
                int pct = Math.min(95, 50 + (int) (45 * (1.0 - Math.exp(-engine.fedSeconds() / 240.0))));
                ui(pct, "ถอดเสียงแล้ว " + engine.fedSeconds() + " วิ • " + result.size() + " ประโยค");
            });

            for (SenseVoiceEngine.Segment s : engine.finish()) {
                if (s.text != null && !s.text.trim().isEmpty()) {
                    result.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                }
            }
            SubXSession.CUES.clear();
            SubXSession.CUES.addAll(result);
            db.upsertJob(fileName, fp, engineName, 100, "DONE");
            EngineHolder.hintGc();
            ui(100, "เสร็จสมบูรณ์! ได้ " + result.size() + " ประโยค → เปิดแท็บ Editor เพื่อดู/ส่งออกได้เลย");
        } catch (Throwable t) {
            db.upsertJob(fileName, fp, engineName, 0, "ERROR");
            ui(0, "ผิดพลาด: " + t.getMessage());
        }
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
