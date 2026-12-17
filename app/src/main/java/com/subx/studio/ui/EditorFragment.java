package com.subx.studio.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.SubtitleExporter;
import com.subx.studio.model.SubXSession;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.model.SubtitleStyle;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class EditorFragment extends Fragment {
    private final SubtitleStyle style = new SubtitleStyle();
    private TextView tvExportPreview;
    private Spinner spFormat, spMode;
    private String pendingExportText = "";

    private final ActivityResultLauncher<String> saveDocLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"), uri -> {
                if (uri == null) return;
                try (OutputStream os = requireContext().getContentResolver().openOutputStream(uri)) {
                    if (os != null) {
                        os.write(pendingExportText.getBytes(StandardCharsets.UTF_8));
                        Toast.makeText(requireContext(), "บันทึกไฟล์ซับเรียบร้อยแล้ว!", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(requireContext(), "บันทึกไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_editor, container, false);
        tvExportPreview = v.findViewById(R.id.tvExportPreview);
        spFormat = v.findViewById(R.id.spExportFormat);
        spMode = v.findViewById(R.id.spExportMode);

        if (SubXSession.CUES.isEmpty()) {
            SubXSession.CUES.add(new SubtitleCue(1, 1000, 3500, "おはようございます", "อรุณสวัสดิ์ครับทุกคน"));
            SubXSession.CUES.add(new SubtitleCue(2, 4000, 7200, "今日はいい天気ですね", "วันนี้อากาศดีจังเลยนะครับ"));
        }

        spFormat.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"SubRip (.srt)", "WebVTT (.vtt + CSS STYLE)", "Plain Text (.txt)"}));
        spMode.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"แปลไทยเท่านั้น (หลัก)", "สองภาษา (Dual Subtitle)", "ต้นฉบับเท่านั้น"}));

        v.findViewById(R.id.btnShiftMinus500).setOnClickListener(b -> shiftAll(-500));
        v.findViewById(R.id.btnShiftMinus100).setOnClickListener(b -> shiftAll(-100));
        v.findViewById(R.id.btnShiftPlus100).setOnClickListener(b -> shiftAll(100));
        v.findViewById(R.id.btnShiftPlus500).setOnClickListener(b -> shiftAll(500));

        v.findViewById(R.id.btnExportSub).setOnClickListener(b -> {
            refreshPreview();
            String ext = spFormat.getSelectedItemPosition() == 1 ? ".vtt"
                    : (spFormat.getSelectedItemPosition() == 2 ? ".txt" : ".srt");
            saveDocLauncher.launch(SubXSession.SOURCE_NAME + ext);
        });

        refreshPreview();
        return v;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (tvExportPreview != null) refreshPreview();
    }

    private void shiftAll(long deltaMs) {
        for (SubtitleCue c : SubXSession.CUES) c.shift(deltaMs);
        refreshPreview();
    }

    private void refreshPreview() {
        List<SubtitleCue> cues = SubXSession.CUES;
        int fPos = spFormat.getSelectedItemPosition();
        SubtitleExporter.Format fmt = fPos == 1 ? SubtitleExporter.Format.VTT
                : (fPos == 2 ? SubtitleExporter.Format.TXT : SubtitleExporter.Format.SRT);
        int mPos = spMode.getSelectedItemPosition();
        SubtitleExporter.Mode mode = mPos == 1 ? SubtitleExporter.Mode.DUAL
                : (mPos == 2 ? SubtitleExporter.Mode.ORIGINAL : SubtitleExporter.Mode.THAI);
        pendingExportText = SubtitleExporter.export(cues, fmt, mode, style);
        tvExportPreview.setText(pendingExportText);
    }
}
