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

public class TranscribeFragment extends Fragment {

    private TextView tvSelectedFile;
    private TextView tvPipelineStage;
    private TextView tvJobHistorySummary;
    private ProgressBar progressPipeline;
    private Uri selectedUri;

    private final ActivityResultLauncher<String[]> filePicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    selectedUri = uri;
                    tvSelectedFile.setText("ไฟล์ที่เลือก: " + uri.getLastPathSegment());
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
                Toast.makeText(requireContext(), "พร้อมเชื่อม EmbeddedSubtitleHarvestService", Toast.LENGTH_SHORT).show());

        v.findViewById(R.id.btnStartJob).setOnClickListener(btn -> {
            String name = selectedUri != null ? String.valueOf(selectedUri.getLastPathSegment()) : "sample_media.mp4";
            db.upsertJob(name, "fp_" + System.currentTimeMillis(), spEngine.getSelectedItem().toString(), 0, "QUEUED");
            progressPipeline.setProgress(25);
            tvPipelineStage.setText("Stage 1/4: AudioDecoder (16kHz Mono) • 25%");
            tvJobHistorySummary.setText("งานที่บันทึกใน SQLite Cache: " + db.getJobCount() + " รายการ");
        });

        v.findViewById(R.id.btnPauseJob).setOnClickListener(btn ->
                tvPipelineStage.setText("พักชั่วคราว (Checkpoint Saved)"));

        v.findViewById(R.id.btnCancelJob).setOnClickListener(btn -> {
            progressPipeline.setProgress(0);
            tvPipelineStage.setText("ยกเลิกงานแล้ว • 0%");
        });

        return v;
    }
}
