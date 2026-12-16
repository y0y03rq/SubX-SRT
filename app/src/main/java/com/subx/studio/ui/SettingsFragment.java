package com.subx.studio.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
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
import com.subx.studio.core.LlmApiClient;
import com.subx.studio.core.PrefsManager;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsFragment extends Fragment {

    private static final String[] PROVIDER_KEYS = {
            PrefsManager.PROVIDER_QWEN,
            PrefsManager.PROVIDER_GROQ,
            PrefsManager.PROVIDER_GEMINI,
            PrefsManager.PROVIDER_OPENAI
    };

    private static final String[] PROVIDER_LABELS = {
            "Qwen (DashScope — แนะนำ)",
            "Groq (OpenAI-Compatible)",
            "Google Gemini (OpenAI-Compatible)",
            "OpenAI / Custom Endpoint"
    };

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private PrefsManager prefs;
    private String currentProvider;

    private EditText etBaseUrl;
    private EditText etModelName;
    private EditText etApiKeys;
    private TextView tvApiKeysLabel;
    private TextView tvTestResult;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_settings, container, false);
        prefs = new PrefsManager(requireContext());
        currentProvider = prefs.getActiveProvider();

        Spinner spProvider = v.findViewById(R.id.spProvider);
        etBaseUrl = v.findViewById(R.id.etBaseUrl);
        etModelName = v.findViewById(R.id.etModelName);
        etApiKeys = v.findViewById(R.id.etApiKeys);
        tvApiKeysLabel = v.findViewById(R.id.tvApiKeysLabel);
        tvTestResult = v.findViewById(R.id.tvTestResult);

        EditText etBatch = v.findViewById(R.id.etBatchSize);
        EditText etContext = v.findViewById(R.id.etContextLines);
        SwitchMaterial swThai = v.findViewById(R.id.swThaiNaturalizer);
        SwitchMaterial swResume = v.findViewById(R.id.swAutoResume);

        Spinner spVad = v.findViewById(R.id.spVadEngine);
        TextView tvVad = v.findViewById(R.id.tvVadThreshold);
        SeekBar sbVad = v.findViewById(R.id.sbVadThreshold);
        EditText etMinSilence = v.findViewById(R.id.etMinSilenceMs);
        EditText etMaxSeg = v.findViewById(R.id.etMaxSegmentSec);
        TextView tvThreads = v.findViewById(R.id.tvCpuThreads);
        SeekBar sbThreads = v.findViewById(R.id.sbCpuThreads);

        spProvider.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, PROVIDER_LABELS));
        spVad.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Silero VAD (silero_vad.onnx)", "TenVad"}));

        int initialProvIdx = 0;
        for (int i = 0; i < PROVIDER_KEYS.length; i++) {
            if (PROVIDER_KEYS[i].equals(currentProvider)) {
                initialProvIdx = i;
                break;
            }
        }
        spProvider.setSelection(initialProvIdx);
        loadProviderFields(currentProvider);

        spProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                saveProviderFields(currentProvider);
                currentProvider = PROVIDER_KEYS[pos];
                prefs.setActiveProvider(currentProvider);
                loadProviderFields(currentProvider);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        etBatch.setText(String.valueOf(prefs.getBatchSize()));
        etContext.setText(String.valueOf(prefs.getContextLines()));
        swThai.setChecked(prefs.isThaiNaturalizer());
        swResume.setChecked(prefs.isAutoResume());

        spVad.setSelection("tenvad".equals(prefs.getVadEngine()) ? 1 : 0);
        int vadProgress = Math.round(prefs.getVadThreshold() * 100f);
        sbVad.setProgress(vadProgress);
        tvVad.setText(String.format(Locale.US, "ความไว VAD (vad_t): %.2f", vadProgress / 100f));
        sbVad.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                tvVad.setText(String.format(Locale.US, "ความไว VAD (vad_t): %.2f", p / 100f));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        etMinSilence.setText(String.valueOf(prefs.getMinSilenceMs()));
        etMaxSeg.setText(String.valueOf(prefs.getMaxSegmentSec()));

        int threads = prefs.getCpuThreads();
        sbThreads.setProgress(threads);
        tvThreads.setText("CPU Threads: " + threads);
        sbThreads.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                int val = Math.max(1, p);
                tvThreads.setText("CPU Threads: " + val);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        v.findViewById(R.id.btnSaveSettings).setOnClickListener(b -> {
            saveProviderFields(currentProvider);
            prefs.setActiveProvider(currentProvider);
            prefs.setBatchSize(parseIntSafe(etBatch.getText().toString(), 20));
            prefs.setContextLines(parseIntSafe(etContext.getText().toString(), 3));
            prefs.setThaiNaturalizer(swThai.isChecked());
            prefs.setAutoResume(swResume.isChecked());
            prefs.setVadEngine(spVad.getSelectedItemPosition() == 1 ? "tenvad" : "silero");
            prefs.setVadThreshold(sbVad.getProgress() / 100f);
            prefs.setMinSilenceMs(parseIntSafe(etMinSilence.getText().toString(), 500));
            prefs.setMaxSegmentSec(parseIntSafe(etMaxSeg.getText().toString(), 15));
            prefs.setCpuThreads(Math.max(1, sbThreads.getProgress()));
            Toast.makeText(requireContext(), "บันทึกการตั้งค่า (" + currentProvider.toUpperCase(Locale.US) + ") เรียบร้อย", Toast.LENGTH_SHORT).show();
        });

        v.findViewById(R.id.btnTestConn).setOnClickListener(b -> {
            saveProviderFields(currentProvider);
            String baseUrl = etBaseUrl.getText().toString().trim();
            String model = etModelName.getText().toString().trim();
            String keys = etApiKeys.getText().toString();
            tvTestResult.setText("กำลังเชื่อมต่อ " + currentProvider.toUpperCase(Locale.US) + " (" + model + ")...");

            ioExecutor.execute(() -> {
                LlmApiClient.ApiResult res = LlmApiClient.testConnection(baseUrl, model, keys);
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (res.ok) {
                            tvTestResult.setText("✓ เชื่อมต่อสำเร็จ (HTTP " + res.httpCode + "): " + res.message);
                        } else {
                            tvTestResult.setText("✕ ไม่สำเร็จ: " + res.message);
                        }
                    });
                }
            });
        });

        return v;
    }

    private void loadProviderFields(String provider) {
        tvApiKeysLabel.setText("API Keys ของ " + provider.toUpperCase(Locale.US) + " (ใส่หลายคีย์คั่นบรรทัดใหม่ กันติด 429)");
        etBaseUrl.setText(prefs.getProviderBaseUrl(provider));
        etModelName.setText(prefs.getProviderModel(provider));
        etApiKeys.setText(prefs.getProviderApiKeys(provider));
    }

    private void saveProviderFields(String provider) {
        if (provider == null) return;
        prefs.setProviderBaseUrl(provider, etBaseUrl.getText().toString().trim());
        prefs.setProviderModel(provider, etModelName.getText().toString().trim());
        prefs.setProviderApiKeys(provider, etApiKeys.getText().toString());
    }

    private int parseIntSafe(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        ioExecutor.shutdownNow();
    }
}
