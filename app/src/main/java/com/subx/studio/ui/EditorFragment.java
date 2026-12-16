package com.subx.studio.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.SubtitleExporter;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.model.SubtitleStyle;

import java.util.ArrayList;
import java.util.List;

public class EditorFragment extends Fragment {

    private final List<SubtitleCue> cues = new ArrayList<>();
    private final SubtitleStyle style = new SubtitleStyle();
    private TextView tvExportPreview;
    private Spinner spFormat;
    private Spinner spMode;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_editor, container, false);
        tvExportPreview = v.findViewById(R.id.tvExportPreview);
        spFormat = v.findViewById(R.id.spExportFormat);
        spMode = v.findViewById(R.id.spExportMode);

        if (cues.isEmpty()) {
            cues.add(new SubtitleCue(1, 1000, 3500, "おはようございます", "อรุณสวัสดิ์ครับทุกคน"));
            cues.add(new SubtitleCue(2, 4000, 7200, "今日はいい天気ですね", "วันนี้อากาศดีจังเลยนะครับ"));
        }

        spFormat.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"WebVTT (.vtt + CSS STYLE)", "SubRip (.srt)", "Plain Text (.txt)"}));
        spMode.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"สองภาษา (Dual Subtitle)", "แปลไทยเท่านั้น", "ต้นฉบับเท่านั้น"}));

        v.findViewById(R.id.btnShiftMinus500).setOnClickListener(b -> shiftAll(-500));
        v.findViewById(R.id.btnShiftMinus100).setOnClickListener(b -> shiftAll(-100));
        v.findViewById(R.id.btnShiftPlus100).setOnClickListener(b -> shiftAll(100));
        v.findViewById(R.id.btnShiftPlus500).setOnClickListener(b -> shiftAll(500));

        v.findViewById(R.id.btnExportSub).setOnClickListener(b -> {
            refreshPreview();
            Toast.makeText(requireContext(), "สร้างตัวอย่างไฟล์ส่งออกแล้ว", Toast.LENGTH_SHORT).show();
        });

        refreshPreview();
        return v;
    }

    private void shiftAll(long deltaMs) {
        for (SubtitleCue c : cues) c.shift(deltaMs);
        refreshPreview();
    }

    private void refreshPreview() {
        int fPos = spFormat.getSelectedItemPosition();
        SubtitleExporter.Format fmt = fPos == 1 ? SubtitleExporter.Format.SRT
                : (fPos == 2 ? SubtitleExporter.Format.TXT : SubtitleExporter.Format.VTT);
        int mPos = spMode.getSelectedItemPosition();
        SubtitleExporter.Mode mode = mPos == 1 ? SubtitleExporter.Mode.THAI
                : (mPos == 2 ? SubtitleExporter.Mode.ORIGINAL : SubtitleExporter.Mode.DUAL);
        tvExportPreview.setText(SubtitleExporter.export(cues, fmt, mode, style));
    }
}
