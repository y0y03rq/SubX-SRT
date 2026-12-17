package com.subx.studio.ui;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.*;
import androidx.fragment.app.Fragment;
import com.subx.studio.R;
import com.subx.studio.core.*;
import java.util.*;

public class TranscribeFragment extends Fragment {
    private TextView tvSelectedFile, tvPipelineStage, tvJobHistorySummary;
    private ProgressBar progressPipeline;

    private final ActivityResultLauncher<String[]> multiPicker =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (uris == null || uris.isEmpty()) return;
                List<String> names = new ArrayList<>();
                for (Uri u : uris) {
                    try { requireContext().getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
                    names.add(queryFileName(u));
                }
                QueueManager.get().addFiles(uris, names);
                Toast.makeText(requireContext(), "เพิ่มเข้าคิวแล้ว (รวม " + QueueManager.get().size() + " ไฟล์)", Toast.LENGTH_SHORT).show();
            });

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_transcribe, container, false);
        tvSelectedFile = v.findViewById(R.id.tvSelectedFile);
        tvPipelineStage = v.findViewById(R.id.tvPipelineStage);
        tvJobHistorySummary = v.findViewById(R.id.tvJobHistorySummary);
        progressPipeline = v.findViewById(R.id.progressPipeline);
        Spinner spTrack = v.findViewById(R.id.spTrackPicker);
        Spinner spEngine = v.findViewById(R.id.spEngine);
        Spinner spLang = v.findViewById(R.id.spSourceLang);

        setupSpinner(spTrack, new String[]{"Track 1 (Default)", "Track 2", "Track 3"});
        setupSpinner(spEngine, new String[]{
                "SenseVoice Offline (ตัวเลือกหลัก / ออฟไลน์)",
                "Custom ASR API (ตั้งค่าเองใน Settings)",
                "Groq Whisper v3 Turbo (Cloud / รองรับเสียงไทย)"
        });
        setupSpinner(spLang, new String[]{"auto (ตรวจจับภาษาอัตโนมัติ)", "ja", "zh", "en", "ko", "th"});

        v.findViewById(R.id.btnPickFile).setOnClickListener(btn -> multiPicker.launch(new String[]{"*/*"}));
        View btnClear = v.findViewById(R.id.btnExtractSub);
        if (btnClear instanceof Button) ((Button) btnClear).setText("ล้างคิวไฟล์");
        btnClear.setOnClickListener(btn -> {
            if (QueueManager.get().isRunning()) Toast.makeText(requireContext(), "กรุณากดยกเลิกก่อนล้างคิวครับ", Toast.LENGTH_SHORT).show();
            else QueueManager.get().clearQueue();
        });

        v.findViewById(R.id.btnStartJob).setOnClickListener(btn -> {
            if (QueueManager.get().size() == 0) { Toast.makeText(requireContext(), "กรุณาเลือกไฟล์ MP4, MP3 หรือ SRT ก่อนครับ", Toast.LENGTH_SHORT).show(); return; }
            int mode = spEngine != null ? spEngine.getSelectedItemPosition() : 0;
            String engName = spEngine != null && spEngine.getSelectedItem() != null ? spEngine.getSelectedItem().toString() : "SenseVoice Offline";
            int lp = spLang != null ? spLang.getSelectedItemPosition() : 0;
            String[] codes = {"auto", "ja", "zh", "en", "ko", "th"};
            if (!QueueManager.get().start(requireContext(), mode, engName, (lp >= 0 && lp < codes.length) ? codes[lp] : "auto", true))
                Toast.makeText(requireContext(), "คิวงานกำลังทำงานอยู่แล้วครับ", Toast.LENGTH_SHORT).show();
        });
        v.findViewById(R.id.btnPauseJob).setOnClickListener(btn -> QueueManager.get().pauseOrCancel(requireContext(), false));
        v.findViewById(R.id.btnCancelJob).setOnClickListener(btn -> QueueManager.get().pauseOrCancel(requireContext(), true));
        return v;
    }

    @Override public void onResume() {
        super.onResume();
        QueueManager.get().setListener((pct, status, summary) -> {
            if (!isAdded()) return;
            progressPipeline.setProgress(pct); tvPipelineStage.setText(status); tvSelectedFile.setText(summary);
            tvJobHistorySummary.setText("งานที่บันทึกใน SQLite Cache: " + new JobDatabaseHelper(requireContext()).getJobCount() + " รายการ");
        });
    }
    @Override public void onDestroyView() { QueueManager.get().setListener(null); super.onDestroyView(); }

    private void setupSpinner(Spinner sp, String[] items) {
        if (sp == null) return;
        ArrayAdapter<String> ad = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
    }

    private String queryFileName(Uri uri) {
        try (Cursor c = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) { int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0) return c.getString(i); }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg.substring(seg.lastIndexOf('/') + 1) : "file";
    }
}
