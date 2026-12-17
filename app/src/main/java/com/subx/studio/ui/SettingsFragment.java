package com.subx.studio.ui;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import androidx.annotation.*;
import androidx.fragment.app.Fragment;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.subx.studio.R;
import com.subx.studio.core.*;
import java.util.Locale;
import java.util.concurrent.*;

public class SettingsFragment extends Fragment {
    private static final String[] PROVIDER_KEYS = { PrefsManager.PROVIDER_QWEN, PrefsManager.PROVIDER_OPENAI, PrefsManager.PROVIDER_GROQ, PrefsManager.PROVIDER_GEMINI };
    private static final String[] PROVIDER_LABELS = {
            "Qwen 3.8 27B (qwen/qwen3.8-27b — แนะนำ)",
            "Custom (กำหนด Endpoint + Model เอง)",
            "Groq (OpenAI-Compatible)",
            "Google Gemini (OpenAI-Compatible)"
    };

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private PrefsManager prefs;
    private String currentProvider;
    private EditText etBaseUrl, etModelName, etApiKeys, etCustomAsrUrl, etCustomAsrModel, etCustomAsrKey, etSystemMemory, etCustomPrompt;
    private TextView tvApiKeysLabel, tvTestResult;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_settings, container, false);
        prefs = new PrefsManager(requireContext());
        currentProvider = prefs.getActiveProvider();

        Spinner spProvider = v.findViewById(R.id.spProvider);
        etBaseUrl = v.findViewById(R.id.etBaseUrl); etModelName = v.findViewById(R.id.etModelName);
        etApiKeys = v.findViewById(R.id.etApiKeys); tvApiKeysLabel = v.findViewById(R.id.tvApiKeysLabel);
        tvTestResult = v.findViewById(R.id.tvTestResult);
        EditText etBatch = v.findViewById(R.id.etBatchSize), etContext = v.findViewById(R.id.etContextLines);
        SwitchMaterial swThai = v.findViewById(R.id.swThaiNaturalizer), swResume = v.findViewById(R.id.swAutoResume);
        Spinner spVad = v.findViewById(R.id.spVadEngine);
        TextView tvVad = v.findViewById(R.id.tvVadThreshold), tvThreads = v.findViewById(R.id.tvCpuThreads);
        SeekBar sbVad = v.findViewById(R.id.sbVadThreshold), sbThreads = v.findViewById(R.id.sbCpuThreads);
        EditText etMinSilence = v.findViewById(R.id.etMinSilenceMs), etMaxSeg = v.findViewById(R.id.etMaxSegmentSec);
        View btnSave = v.findViewById(R.id.btnSaveSettings);
        injectCustomSections(btnSave);

        spProvider.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, PROVIDER_LABELS));
        spVad.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, new String[]{"Silero VAD (silero_vad.onnx)", "TenVad"}));

        int initIdx = 0;
        for (int i = 0; i < PROVIDER_KEYS.length; i++) if (PROVIDER_KEYS[i].equals(currentProvider)) { initIdx = i; break; }
        spProvider.setSelection(initIdx); loadProviderFields(currentProvider);
        spProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View vw, int pos, long id) {
                saveProviderFields(currentProvider); currentProvider = PROVIDER_KEYS[pos];
                prefs.setActiveProvider(currentProvider); loadProviderFields(currentProvider);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        etBatch.setText(String.valueOf(prefs.getBatchSize())); etContext.setText(String.valueOf(prefs.getContextLines()));
        swThai.setChecked(prefs.isThaiNaturalizer()); swResume.setChecked(prefs.isAutoResume());
        spVad.setSelection("tenvad".equals(prefs.getVadEngine()) ? 1 : 0);
        int vp = Math.round(prefs.getVadThreshold() * 100f); sbVad.setProgress(vp);
        tvVad.setText(String.format(Locale.US, "ความไว VAD (vad_t): %.2f", vp / 100f));
        sbVad.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { tvVad.setText(String.format(Locale.US, "ความไว VAD (vad_t): %.2f", p / 100f)); }
            @Override public void onStartTrackingTouch(SeekBar s) {} @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        etMinSilence.setText(String.valueOf(prefs.getMinSilenceMs())); etMaxSeg.setText(String.valueOf(prefs.getMaxSegmentSec()));
        int th = prefs.getCpuThreads(); sbThreads.setProgress(th); tvThreads.setText("CPU Threads: " + th);
        sbThreads.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { tvThreads.setText("CPU Threads: " + Math.max(1, p)); }
            @Override public void onStartTrackingTouch(SeekBar s) {} @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        btnSave.setOnClickListener(b -> {
            saveProviderFields(currentProvider); prefs.setActiveProvider(currentProvider);
            prefs.setBatchSize(parseInt(etBatch.getText().toString(), 15));
            prefs.setContextLines(parseInt(etContext.getText().toString(), 3));
            prefs.setThaiNaturalizer(swThai.isChecked()); prefs.setAutoResume(swResume.isChecked());
            prefs.setVadEngine(spVad.getSelectedItemPosition() == 1 ? "tenvad" : "silero");
            prefs.setVadThreshold(sbVad.getProgress() / 100f);
            prefs.setMinSilenceMs(parseInt(etMinSilence.getText().toString(), 500));
            prefs.setMaxSegmentSec(parseInt(etMaxSeg.getText().toString(), 15));
            prefs.setCpuThreads(Math.max(1, sbThreads.getProgress()));
            if (etCustomAsrUrl != null) prefs.setCustomAsrUrl(etCustomAsrUrl.getText().toString());
            if (etCustomAsrModel != null) prefs.setCustomAsrModel(etCustomAsrModel.getText().toString());
            if (etCustomAsrKey != null) prefs.setCustomAsrKey(etCustomAsrKey.getText().toString());
            if (etSystemMemory != null) prefs.setSystemMemory(etSystemMemory.getText().toString());
            if (etCustomPrompt != null) prefs.setCustomPrompt(etCustomPrompt.getText().toString());
            Toast.makeText(requireContext(), "บันทึกการตั้งค่าทั้งหมดเรียบร้อยแล้ว!", Toast.LENGTH_SHORT).show();
        });

        v.findViewById(R.id.btnTestConn).setOnClickListener(b -> {
            saveProviderFields(currentProvider);
            String u = etBaseUrl.getText().toString().trim(), m = etModelName.getText().toString().trim(), k = etApiKeys.getText().toString();
            tvTestResult.setText("กำลังเชื่อมต่อ " + currentProvider.toUpperCase(Locale.US) + " (" + m + ")...");
            io.execute(() -> {
                LlmApiClient.ApiResult res = LlmApiClient.testConnection(u, m, k);
                if (getActivity() != null) getActivity().runOnUiThread(() ->
                        tvTestResult.setText(res.ok ? "✓ สำเร็จ (HTTP " + res.httpCode + "): " + res.message : "✕ ไม่สำเร็จ: " + res.message));
            });
        });
        return v;
    }

    private void injectCustomSections(View anchor) {
        if (anchor == null || !(anchor.getParent() instanceof LinearLayout)) return;
        LinearLayout parent = (LinearLayout) anchor.getParent();
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(0, 16, 0, 16);
        box.addView(title("ตั้งค่าตัวถอดเสียง Custom (Custom ASR API)"));
        box.addView(lbl("Custom ASR Endpoint URL:")); etCustomAsrUrl = single("https://api.groq.com/openai/v1/audio/transcriptions", prefs.getCustomAsrUrl()); box.addView(etCustomAsrUrl);
        box.addView(lbl("Custom ASR Model:")); etCustomAsrModel = single("whisper-large-v3-turbo", prefs.getCustomAsrModel()); box.addView(etCustomAsrModel);
        box.addView(lbl("Custom ASR API Key (เว้นว่างได้):")); etCustomAsrKey = single("gsk_... หรือ sk-...", prefs.getCustomAsrKey()); box.addView(etCustomAsrKey);
        box.addView(title("System Memory & Custom Prompt (สำหรับแปลไทย)"));
        box.addView(lbl("System Memory (จำชื่อตัวละคร / คำศัพท์เฉพาะ):")); etSystemMemory = multi("เช่น ตัวเอกชื่อ อาคิระ พูดสุภาพ...", prefs.getSystemMemory()); box.addView(etSystemMemory);
        box.addView(lbl("Custom Prompt (คำสั่งแปลกำหนดเอง):")); etCustomPrompt = multi("เช่น แปลเป็นภาษาพูดธรรมชาติ กระชับ...", prefs.getCustomPrompt()); box.addView(etCustomPrompt);
        parent.addView(box, Math.max(0, parent.indexOfChild(anchor)));
    }

    private TextView title(String t) { TextView tv = new TextView(requireContext()); tv.setText(t); tv.setTypeface(null, Typeface.BOLD); tv.setTextSize(15f); tv.setPadding(0, 20, 0, 4); return tv; }
    private TextView lbl(String t) { TextView tv = new TextView(requireContext()); tv.setText(t); tv.setTextSize(13f); tv.setPadding(0, 8, 0, 2); return tv; }
    private EditText single(String h, String v) { EditText e = new EditText(requireContext()); e.setHint(h); e.setText(v); e.setSingleLine(true); return e; }
    private EditText multi(String h, String v) { EditText e = new EditText(requireContext()); e.setHint(h); e.setText(v); e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE); e.setMinLines(3); e.setGravity(Gravity.TOP | Gravity.START); return e; }
    private void loadProviderFields(String p) { tvApiKeysLabel.setText("API Keys ของ " + p.toUpperCase(Locale.US)); etBaseUrl.setText(prefs.getProviderBaseUrl(p)); etModelName.setText(prefs.getProviderModel(p)); etApiKeys.setText(prefs.getProviderApiKeys(p)); }
    private void saveProviderFields(String p) { if (p == null) return; prefs.setProviderBaseUrl(p, etBaseUrl.getText().toString().trim()); prefs.setProviderModel(p, etModelName.getText().toString().trim()); prefs.setProviderApiKeys(p, etApiKeys.getText().toString()); }
    private int parseInt(String s, int d) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return d; } }
    @Override public void onDestroy() { super.onDestroy(); io.shutdownNow(); }
}
