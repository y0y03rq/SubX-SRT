package com.subx.studio.ui.home;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.result.ActivityResultLauncher;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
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
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.export.CentralizedExportEngine;
import com.subx.studio.service.SubXForegroundService;
import com.subx.studio.transcribe.AudioTrackInfo;
import com.subx.studio.transcribe.StreamingAudioDecoder;
import com.subx.studio.ui.StudioSessionStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HomeProFragment extends Fragment {
    private final ActivityResultLauncher<String[]> batchFilesPicker = registerForActivityResult(
        new ActivityResultContracts.OpenMultipleDocuments(),
        uris -> HomeBatchQueueHelper.onFilesPicked(getContext(), uris, getView()));

    private static final int REQ_PICK_MEDIA = 4001;
    private static final int REQ_NOTIF_PERM = 5001;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView tvSelectedFile, tvFileMeta, tvBadge, tvPercent, tvDetail;
    private TextView stepDecode, stepAsr, stepTranslate, stepExport;
    private ProgressBar progressPipeline;
    private Spinner spinnerTrack;
    private Button btnCancel;

    private final BroadcastReceiver progressReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String stage = intent.getStringExtra("stage");
            int pct = intent.getIntExtra("percent", 0);
            String detail = intent.getStringExtra("detail");
            boolean active = intent.getBooleanExtra("active", false);
            if (btnCancel != null) btnCancel.setVisibility(active ? View.VISIBLE : View.GONE);
            updateStage(stage != null ? stage : "IDLE", pct, detail != null ? detail : "");
        }
    };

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
        v.findViewById(R.id.btn_start_asr).setOnClickListener(x -> startForegroundAction(SubXForegroundService.ACTION_START_ASR));
        v.findViewById(R.id.btn_run_translate).setOnClickListener(x -> startForegroundAction(SubXForegroundService.ACTION_START_TRANSLATE));
        v.findViewById(R.id.btn_quick_export).setOnClickListener(x -> runQuickExport());
        btnCancel.setOnClickListener(x -> {
            Context ctx = getContext();
            if (ctx != null) {
                Intent i = new Intent(ctx, SubXForegroundService.class).setAction(SubXForegroundService.ACTION_CANCEL);
                ctx.startService(i);
            }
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

        requestNotifPermissionIfNeeded();
        refreshUiFromSession();
        HomeBatchQueueHelper.bind(this, v, batchFilesPicker);
        return v;
    }

    @Override
    public void onStart() {
        super.onStart();
        Context ctx = getContext();
        if (ctx != null) {
            IntentFilter filter = new IntentFilter(SubXForegroundService.ACTION_PROGRESS_UPDATE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(progressReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                ctx.registerReceiver(progressReceiver, filter);
            }
        }
        refreshUiFromSession();
    }

    @Override
    public void onStop() {
        super.onStop();
        Context ctx = getContext();
        if (ctx != null) {
            try { ctx.unregisterReceiver(progressReceiver); } catch (Exception ignored) {}
        }
    }

    private void requestNotifPermissionIfNeeded() {
        Context ctx = getContext();
        if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
            }
        }
    }

    private void startForegroundAction(String action) {
        Context ctx = getContext();
        StudioSessionStore s = StudioSessionStore.get();
        if (ctx == null) return;
        if (SubXForegroundService.ACTION_START_ASR.equals(action) && s.selectedMediaUri == null) {
            Toast.makeText(ctx, "กรุณาเลือกไฟล์สื่อก่อนครับ", Toast.LENGTH_SHORT).show();
            return;
        }
        if (SubXForegroundService.ACTION_START_TRANSLATE.equals(action) && s.cues.isEmpty()) {
            Toast.makeText(ctx, "ยังไม่มีซับต้นฉบับ — กรุณาถอดเสียงหรือเพิ่ม Cue ในแท็บ Studio ก่อน", Toast.LENGTH_SHORT).show();
            return;
        }
        btnCancel.setVisibility(View.VISIBLE);
        Intent svc = new Intent(ctx, SubXForegroundService.class).setAction(action);
        ContextCompat.startForegroundService(ctx, svc);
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
        if (progressPipeline == null) return;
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
