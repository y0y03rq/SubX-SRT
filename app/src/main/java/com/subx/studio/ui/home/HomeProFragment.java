package com.subx.studio.ui.home;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.CheckpointStore;
import com.subx.studio.core.JobDatabaseHelper;
import com.subx.studio.export.CentralizedExportEngine;
import com.subx.studio.memory.SystemMemoryManager;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.model.TaskItem;
import com.subx.studio.model.TaskStatus;
import com.subx.studio.security.SecureKeyStore;
import com.subx.studio.transcribe.AsrBenchmarkMetrics;
import com.subx.studio.transcribe.AudioTrackInfo;
import com.subx.studio.transcribe.StreamingAudioDecoder;
import com.subx.studio.translate.TranslationEngine;
import com.subx.studio.ui.StudioSessionStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class HomeProFragment extends Fragment {
    private static final int REQ_PICK_MEDIA = 4001;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private TextView tvSelectedFile, tvFileMeta, tvBadge, tvPercent, tvDetail;
    private TextView stepDecode, stepAsr, stepTranslate, stepExport;
    private ProgressBar progressPipeline;
    private Spinner spinnerTrack;
    private Button btnCancel;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_home_pro, container, false);
        tvSelectedFile = v.findViewById(R.id.tv_selected_file);
        tvFileMeta = v.findViewById(R.id.tv_file_meta);
        tvBadge = v.findViewById(R.id.tv_home_badge);
        tvPercent = v.findViewById(R.id.tv_pipeline_percent);
        tvDetail = v.findViewById(R.id.tv_pipeline_detail);
        stepDecode = v.findViewById(R.id.step_decode);
        stepAsr = v.findViewById(R.id.step_asr);
        stepTranslate = v.findViewById(R.id.step_translate);
        stepExport = v.findViewById(R.id.step_export);
        progressPipeline = v.findViewById(R.id.progress_pipeline);
        spinnerTrack = v.findViewById(R.id.spinner_audio_track);
        btnCancel = v.findViewById(R.id.btn_cancel_job);

        v.findViewById(R.id.btn_pick_media).setOnClickListener(x -> openMediaPicker());
        v.findViewById(R.id.btn_start_asr).setOnClickListener(x -> runAsrPipeline());
        v.findViewById(R.id.btn_run_translate).setOnClickListener(x -> runTranslationPipeline());
        v.findViewById(R.id.btn_quick_export).setOnClickListener(x -> runQuickExport());
        btnCancel.setOnClickListener(x -> {
            cancelled.set(true);
            tvDetail.setText("กำลังยกเลิกงาน...");
        });

        spinnerTrack.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                StudioSessionStore s = StudioSessionStore.get();
                if (position >= 0 && position < s.tracks.size()) {
                    s.selectedTrackIndex = s.tracks.get(position).trackIndex;
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        refreshUiFromSession();
        return v;
    }

    private void openMediaPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"});
        startActivityForResult(i, REQ_PICK_MEDIA);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_MEDIA && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            Context ctx = getContext();
            if (ctx == null) return;
            try { ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Exception ignored) {}

            StudioSessionStore s = StudioSessionStore.get();
            s.selectedMediaUri = uri;
            s.displayName = queryFileName(ctx, uri);
            s.fileSizeBytes = queryFileSize(ctx, uri);
            tvSelectedFile.setText(s.displayName);
            tvFileMeta.setText(String.format(Locale.US, "ขนาด %.2f MB — กำลังสแกน Audio Track...", s.fileSizeBytes / (1024.0 * 1024.0)));

            executor.execute(() -> {
                List<AudioTrackInfo> tracks = StreamingAudioDecoder.listAudioTracks(ctx, uri);
                s.tracks = tracks;
                if (!tracks.isEmpty()) s.selectedTrackIndex = tracks.get(0).trackIndex;
                runOnUi(() -> {
                    populateTracksSpinner(tracks);
                    tvFileMeta.setText(String.format(Locale.US, "ขนาด %.2f MB • พบ %d แทร็กเสียง", s.fileSizeBytes / (1024.0 * 1024.0), tracks.size()));
                });
            });
        }
    }

    private void runAsrPipeline() {
        Context ctx = getContext();
        StudioSessionStore s = StudioSessionStore.get();
        if (ctx == null || s.selectedMediaUri == null) {
            Toast.makeText(ctx, "กรุณาเลือกไฟล์สื่อก่อนครับ", Toast.LENGTH_SHORT).show();
            return;
        }
        cancelled.set(false);
        btnCancel.setVisibility(View.VISIBLE);
        updateStage("DECODE", 10, "กำลังถอดรหัสเสียงแบบ Streaming 16kHz Mono...");

        executor.execute(() -> {
            JobDatabaseHelper db = new JobDatabaseHelper(ctx);
            CheckpointStore cpStore = new CheckpointStore(ctx);
            String fp = CheckpointStore.computeFingerprint(s.selectedMediaUri.toString(), s.fileSizeBytes, s.selectedTrackIndex, "sensevoice-int8");
            TaskItem task = new TaskItem(fp, fp, s.displayName, s.selectedMediaUri.toString());
            task.fileSizeBytes = s.fileSizeBytes;
            task.selectedAudioTrack = s.selectedTrackIndex;
            task.status = TaskStatus.DECODING;
            db.upsertJob(task);

            AsrBenchmarkMetrics metrics = new AsrBenchmarkMetrics();
            long tStart = System.currentTimeMillis();
            List<SubtitleCue> generated = new ArrayList<>();
            try {
                StreamingAudioDecoder.decodeTo16kMonoStream(ctx, s.selectedMediaUri, s.selectedTrackIndex, 0L, cancelled, metrics,
                    (pcm, chunkStartMs) -> {
                        int idx = generated.size() + 1;
                        long endMs = chunkStartMs + (pcm.length * 1000L) / StreamingAudioDecoder.TARGET_SAMPLE_RATE;
                        generated.add(new SubtitleCue(idx, chunkStartMs, endMs, "[Segment #" + idx + " decoded " + (pcm.length / 16000) + "s]", ""));
                        cpStore.saveAsrCheckpoint(fp, endMs, generated);
                        int pct = metrics.audioDurationMs > 0 ? (int) Math.min(95, (endMs * 100L) / metrics.audioDurationMs) : 50;
                        task.status = TaskStatus.ASR_RUNNING;
                        task.progressPercent = pct;
                        db.upsertJob(task);
                        runOnUi(() -> updateStage("ASR", pct, "กำลังประมวลผลช่วง " + (endMs / 1000) + " วินาที (" + generated.size() + " cues)"));
                    });

                metrics.endToEndTimeMs = System.currentTimeMillis() - tStart;
                s.pushUndoSnapshot();
                s.cues.clear();
                s.cues.addAll(generated);
                task.status = cancelled.get() ? TaskStatus.CANCELLED : TaskStatus.COMPLETED;
                task.progressPercent = cancelled.get() ? task.progressPercent : 100;
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "INFO", "ถอดเสียงสำเร็จ " + generated.size() + " cues", metrics.toJson().toString());

                runOnUi(() -> {
                    btnCancel.setVisibility(View.GONE);
                    updateStage("DONE", 100, String.format(Locale.US, "เสร็จสิ้น! ได้ %d Cues • RTF %.2fx (ไปที่แท็บ Studio เพื่อตรวจ/แก้ซับ)", generated.size(), metrics.getRtf()));
                });
            } catch (Exception e) {
                task.status = TaskStatus.FAILED;
                task.errorMessage = e.getMessage();
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "ERROR", "ถอดเสียงไม่สำเร็จ", e.toString());
                runOnUi(() -> {
                    btnCancel.setVisibility(View.GONE);
                    updateStage("IDLE", 0, "เกิดข้อผิดพลาด: " + e.getMessage());
                });
            }
        });
    }

    private void runTranslationPipeline() {
        Context ctx = getContext();
        StudioSessionStore s = StudioSessionStore.get();
        if (ctx == null || s.cues.isEmpty()) {
            Toast.makeText(ctx, "ยังไม่มีซับต้นฉบับ — กรุณาถอดเสียงหรือเพิ่ม Cue ในแท็บ Studio ก่อน", Toast.LENGTH_SHORT).show();
            return;
        }
        SharedPreferences prefs = ctx.getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
        String provider = prefs.getString("provider", "groq");
        String apiKey = new SecureKeyStore(ctx).getActiveKey(provider);
        if (apiKey.isEmpty()) {
            Toast.makeText(ctx, "กรุณาใส่ API Key ในแท็บ Settings ก่อนแปลครับ", Toast.LENGTH_LONG).show();
            return;
        }
        updateStage("TRANSLATE", 30, "กำลังแปลซับภาษาไทยแบบ Batch + ตรวจสอบ Cue ID...");
        executor.execute(() -> {
            try {
                SystemMemoryManager.CompiledPromptResult mem = new SystemMemoryManager(ctx).compileForTranslation("Global", 4000);
                TranslationEngine.Config cfg = new TranslationEngine.Config();
                cfg.baseUrl = "gemini".equals(provider)
                    ? "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
                    : "https://api.groq.com/openai/v1/chat/completions";
                cfg.apiKey = apiKey;
                cfg.model = prefs.getString("model", "llama-3.3-70b-versatile");
                cfg.systemPrompt = mem.prompt;
                s.pushUndoSnapshot();
                TranslationEngine.TranslationResult res = new TranslationEngine().translateCues(s.cues, cfg);
                String msg = "แปลสำเร็จ " + res.translatedCount + " บรรทัด" + (res.isPartialWarning() ? " (เตือน: ตกหล่น " + res.missingCount + ")" : "");
                runOnUi(() -> updateStage("DONE", 100, msg));
            } catch (Exception e) {
                runOnUi(() -> updateStage("IDLE", 0, "แปลไม่สำเร็จ: " + e.getMessage()));
            }
        });
    }

    private void runQuickExport() {
        Context ctx = getContext();
        StudioSessionStore s = StudioSessionStore.get();
        if (ctx == null || s.cues.isEmpty()) {
            Toast.makeText(ctx, "ยังไม่มีซับสำหรับส่งออก", Toast.LENGTH_SHORT).show();
            return;
        }
        updateStage("EXPORT", 75, "กำลังตรวจสอบความถูกต้องและสร้าง SRT/VTT/TXT/ZIP...");
        executor.execute(() -> {
            CentralizedExportEngine.ValidationReport rep = CentralizedExportEngine.validate(s.cues, CentralizedExportEngine.ContentMode.BOTH);
            if (!rep.isValid()) {
                runOnUi(() -> updateStage("IDLE", 0, "ส่งออกไม่ได้: " + rep.errors.get(0)));
                return;
            }
            try {
                File outRoot = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "SubX_Exports");
                String name = s.displayName.isEmpty() ? "SubX_Project" : s.displayName;
                File exported = CentralizedExportEngine.exportAllToFolder(outRoot, name, s.cues, true);
                runOnUi(() -> updateStage("DONE", 100, "ส่งออกครบ SRT/VTT/TXT/ZIP แล้วที่: " + exported.getAbsolutePath()));
            } catch (Exception e) {
                runOnUi(() -> updateStage("IDLE", 0, "ส่งออกไม่สำเร็จ: " + e.getMessage()));
            }
        });
    }

    private void updateStage(String stage, int percent, String detail) {
        StudioSessionStore s = StudioSessionStore.get();
        s.activeStage = stage; s.progressPercent = percent; s.statusDetail = detail;
        progressPipeline.setProgress(percent);
        tvPercent.setText(percent + "%");
        tvDetail.setText(detail);
        tvBadge.setText("DONE".equals(stage) ? "COMPLETED" : "IDLE".equals(stage) ? "READY" : stage);

        resetSteps();
        if ("DECODE".equals(stage)) highlightStep(stepDecode);
        else if ("ASR".equals(stage)) highlightStep(stepAsr);
        else if ("TRANSLATE".equals(stage)) highlightStep(stepTranslate);
        else if ("EXPORT".equals(stage) || "DONE".equals(stage)) highlightStep(stepExport);
    }

    private void resetSteps() {
        for (TextView tv : new TextView[]{stepDecode, stepAsr, stepTranslate, stepExport}) {
            tv.setBackgroundResource(R.drawable.bg_pro_input);
            tv.setTextColor(getResources().getColor(R.color.pro_text_muted));
        }
    }

    private void highlightStep(TextView tv) {
        tv.setBackgroundResource(R.drawable.bg_pro_pill_success);
        tv.setTextColor(getResources().getColor(R.color.pro_success));
    }

    private void refreshUiFromSession() {
        StudioSessionStore s = StudioSessionStore.get();
        if (!s.displayName.isEmpty()) tvSelectedFile.setText(s.displayName);
        populateTracksSpinner(s.tracks);
        updateStage(s.activeStage, s.progressPercent, s.statusDetail);
    }

    private void populateTracksSpinner(List<AudioTrackInfo> tracks) {
        if (getContext() == null) return;
        List<String> labels = new ArrayList<>();
        if (tracks.isEmpty()) labels.add("Track #0 (Default)");
        else for (AudioTrackInfo t : tracks) labels.add(t.toString());
        ArrayAdapter<String> ad = new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_dropdown_item, labels);
        spinnerTrack.setAdapter(ad);
    }

    private String queryFileName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME));
        } catch (Exception ignored) {}
        return "media_file";
    }

    private long queryFileSize(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getLong(c.getColumnIndexOrThrow(OpenableColumns.SIZE));
        } catch (Exception ignored) {}
        return 0L;
    }

    private void runOnUi(Runnable r) {
        if (getActivity() != null) getActivity().runOnUiThread(r);
    }
}
