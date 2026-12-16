package com.subx.studio.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.switchmaterial.SwitchMaterial;
import com.subx.studio.R;
import com.subx.studio.core.ApiKeyRotator;
import com.subx.studio.core.PrefsManager;

import java.util.Locale;

public class SettingsFragment extends Fragment {

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_settings, container, false);
        PrefsManager prefs = new PrefsManager(requireContext());

        Spinner spVad = v.findViewById(R.id.spVadEngine);
        Spinner spProvider = v.findViewById(R.id.spProvider);
        TextView tvVad = v.findViewById(R.id.tvVadThreshold);
        SeekBar sbVad = v.findViewById(R.id.sbVadThreshold);
        EditText etModel = v.findViewById(R.id.etModelName);
        EditText etKeys = v.findViewById(R.id.etApiKeys);
        SwitchMaterial swThai = v.findViewById(R.id.swThaiNaturalizer);
        SwitchMaterial swResume = v.findViewById(R.id.swAutoResume);

        spVad.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Silero VAD (silero_vad.onnx)", "TenVad"}));
        spProvider.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Qwen", "Groq", "Gemini", "OpenAI-Compatible", "ML Kit (Offline)"}));

        int vadProgress = Math.round(prefs.getVadThreshold() * 100f);
        sbVad.setProgress(vadProgress);
        tvVad.setText(String.format(Locale.US, "VAD Sensitivity (vad_t): %.2f", vadProgress / 100f));

        sbVad.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                tvVad.setText(String.format(Locale.US, "VAD Sensitivity (vad_t): %.2f", p / 100f));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        etModel.setText(prefs.getModelName());
        etKeys.setText(prefs.getApiKeysRaw());
        swThai.setChecked(prefs.isThaiNaturalizer());
        swResume.setChecked(prefs.isAutoResume());

        v.findViewById(R.id.btnSaveSettings).setOnClickListener(b -> {
            prefs.setVadThreshold(sbVad.getProgress() / 100f);
            prefs.setProvider(spProvider.getSelectedItem().toString());
            prefs.setModelName(etModel.getText().toString().trim());
            prefs.setApiKeysRaw(etKeys.getText().toString());
            prefs.setThaiNaturalizer(swThai.isChecked());
            prefs.setAutoResume(swResume.isChecked());
            Toast.makeText(requireContext(), "บันทึกการตั้งค่าเรียบร้อยแล้ว", Toast.LENGTH_SHORT).show();
        });

        v.findViewById(R.id.btnTestConn).setOnClickListener(b -> {
            ApiKeyRotator rotator = new ApiKeyRotator(etKeys.getText().toString());
            Toast.makeText(requireContext(),
                    "พร้อมสลับคีย์ทั้งหมด " + rotator.count() + " คีย์ (" + spProvider.getSelectedItem() + ")",
                    Toast.LENGTH_SHORT).show();
        });

        return v;
    }
}
