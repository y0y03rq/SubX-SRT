package com.subx.studio.ui.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.ProPrefs;
import com.subx.studio.memory.SystemMemoryManager;
import com.subx.studio.security.ApiKeyTester;
import com.subx.studio.security.SecureKeyStore;
import com.subx.studio.transcribe.SenseVoiceBridge;
import android.widget.ProgressBar;
import android.widget.Button;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;

public class SettingsProFragment extends Fragment {
    private final String[] providers = {"groq", "gemini", "custom"};
    private Spinner spinnerProvider;
    private EditText etApiKey, etModel, etMemory, etCustomUrl;
    private TextView tvTestStatus, tvMemWarning;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_settings_pro, container, false);
        spinnerProvider = v.findViewById(R.id.spinner_provider);
        etApiKey = v.findViewById(R.id.et_api_key);
        etModel = v.findViewById(R.id.et_model_name);
        etMemory = v.findViewById(R.id.et_system_memory);
        etCustomUrl = v.findViewById(R.id.et_custom_base_url);
        tvTestStatus = v.findViewById(R.id.tv_key_test_status);
        tvMemWarning = v.findViewById(R.id.tv_memory_warning);
        LinearLayout advContent = v.findViewById(R.id.layout_advanced_content);
        TextView btnToggleAdv = v.findViewById(R.id.btn_toggle_advanced);

        Context ctx = requireContext();
        SharedPreferences prefs = ctx.getSharedPreferences(ProPrefs.FILE, Context.MODE_PRIVATE);
        SecureKeyStore keyStore = new SecureKeyStore(ctx);
        SystemMemoryManager memMgr = new SystemMemoryManager(ctx);

        
        TextView tvModelStatus = v.findViewById(R.id.tv_model_status);
        ProgressBar pbModel = v.findViewById(R.id.progress_model_dl);
        Button btnDlModel = v.findViewById(R.id.btn_download_sensevoice);
        boolean ready = SenseVoiceBridge.isModelReady(ctx);
        tvModelStatus.setText(ready ? "✅ โมเดล SenseVoice พร้อมใช้งานออฟไลน์แล้ว" : "⚠️ ยังไม่ได้ดาวน์โหลดโมเดล (model.int8.onnx ~239 MB)");
        btnDlModel.setText(ready ? "🔄 ดาวน์โหลดโมเดลใหม่" : "⬇️ ดาวน์โหลดโมเดล SenseVoice (~239 MB)");
        btnDlModel.setOnClickListener(x -> {
            btnDlModel.setEnabled(false);
            pbModel.setVisibility(View.VISIBLE);
            pbModel.setProgress(0);
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    SenseVoiceBridge.downloadModels(ctx, (txt, pct) -> {
                        if (getActivity() != null) getActivity().runOnUiThread(() -> {
                            tvModelStatus.setText(txt);
                            pbModel.setProgress(pct);
                        });
                    });
                    if (getActivity() != null) getActivity().runOnUiThread(() -> {
                        tvModelStatus.setText("✅ ดาวน์โหลดสำเร็จ! โมเดล SenseVoice พร้อมใช้งานแล้ว");
                        btnDlModel.setEnabled(true);
                        btnDlModel.setText("🔄 ดาวน์โหลดโมเดลใหม่");
                    });
                } catch (Exception e) {
                    if (getActivity() != null) getActivity().runOnUiThread(() -> {
                        tvModelStatus.setText("❌ ดาวน์โหลดไม่สำเร็จ: " + e.getMessage());
                        btnDlModel.setEnabled(true);
                    });
                }
            });
        });

        spinnerProvider.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, providers));
        String savedProv = prefs.getString("provider", "groq");
        for (int i = 0; i < providers.length; i++) if (providers[i].equals(savedProv)) spinnerProvider.setSelection(i);

        spinnerProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View vw, int pos, long id) {
                String pr = providers[pos];
                prefs.edit().putString("provider", pr).apply();
                etApiKey.setText(keyStore.getActiveKey(pr));
                etModel.setText(ProPrefs.model(prefs, pr));   // each provider keeps its own model (Gemini used to inherit the Groq one)
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        etModel.setText(ProPrefs.model(prefs, savedProv));
        etCustomUrl.setText(ProPrefs.customBaseUrl(prefs));
        List<SystemMemoryManager.MemoryEntry> entries = memMgr.getEntries();
        if (!entries.isEmpty()) etMemory.setText(entries.get(0).content);

        // Progressive Disclosure Accordion
        btnToggleAdv.setOnClickListener(x -> {
            boolean show = advContent.getVisibility() != View.VISIBLE;
            advContent.setVisibility(show ? View.VISIBLE : View.GONE);
            btnToggleAdv.setText(show
                ? "⚙️ ตั้งค่าขั้นสูง (Model / System Memory / Prompt) ▲"
                : "⚙️ ตั้งค่าขั้นสูง (Model / System Memory / Prompt) ▼");
        });

        v.findViewById(R.id.btn_save_key).setOnClickListener(x -> {
            String pr = providers[spinnerProvider.getSelectedItemPosition()];
            String key = etApiKey.getText().toString().trim();
            keyStore.saveKeys(pr, Collections.singletonList(new SecureKeyStore.KeyEntry("default_" + pr, pr, "Primary", key, true)));
            Toast.makeText(ctx, "เข้ารหัสและบันทึกคีย์ " + pr + " เรียบร้อย", Toast.LENGTH_SHORT).show();
        });

        v.findViewById(R.id.btn_test_key).setOnClickListener(x -> {
            String pr = providers[spinnerProvider.getSelectedItemPosition()];
            String key = etApiKey.getText().toString().trim();
            String url = ProPrefs.endpoint(prefs, pr).replace("/chat/completions", "/models");
            tvTestStatus.setVisibility(View.VISIBLE);
            tvTestStatus.setText("กำลังทดสอบการเชื่อมต่อ...");
            tvTestStatus.setBackgroundResource(R.drawable.bg_pro_pill_info);
            tvTestStatus.setTextColor(getResources().getColor(R.color.pro_info));

            Executors.newSingleThreadExecutor().execute(() -> {
                ApiKeyTester.TestStatus st = ApiKeyTester.testKey(url, key);
                if (getActivity() != null) getActivity().runOnUiThread(() -> showTestResult(st));
            });
        });

        v.findViewById(R.id.btn_save_advanced).setOnClickListener(x -> {
            String curProv = providers[spinnerProvider.getSelectedItemPosition()];
            ProPrefs.setModel(prefs, curProv, etModel.getText().toString());
            ProPrefs.setCustomBaseUrl(prefs, etCustomUrl.getText().toString());
            String memText = etMemory.getText().toString().trim();
            memMgr.saveEntries(Collections.singletonList(new SystemMemoryManager.MemoryEntry("global_1", "Global", "Style", memText, true)));
            SystemMemoryManager.CompiledPromptResult check = memMgr.compileForTranslation("Global", 4000);
            if (!check.omittedEntryIds.isEmpty()) {
                tvMemWarning.setVisibility(View.VISIBLE);
                tvMemWarning.setText("⚠️ ข้อความ Memory เกินงบ 4,000 ตัวอักษร กรุณาย่อข้อความให้กระชับ");
            } else {
                tvMemWarning.setVisibility(View.GONE);
            }
            Toast.makeText(ctx, "บันทึกตั้งค่าขั้นสูงเรียบร้อย", Toast.LENGTH_SHORT).show();
        });

        return v;
    }

    private void showTestResult(ApiKeyTester.TestStatus st) {
        if (st == ApiKeyTester.TestStatus.SUCCESS) {
            tvTestStatus.setText("✅ คีย์ใช้งานได้ (Connected)");
            tvTestStatus.setBackgroundResource(R.drawable.bg_pro_pill_success);
            tvTestStatus.setTextColor(getResources().getColor(R.color.pro_success));
        } else if (st == ApiKeyTester.TestStatus.RATE_LIMIT) {
            tvTestStatus.setText("⚠️ ติด Rate Limit (429)");
            tvTestStatus.setBackgroundResource(R.drawable.bg_pro_pill_warning);
            tvTestStatus.setTextColor(getResources().getColor(R.color.pro_warning));
        } else {
            tvTestStatus.setText("❌ ทดสอบไม่ผ่าน: " + st.name());
            tvTestStatus.setBackgroundResource(R.drawable.bg_pro_pill_error);
            tvTestStatus.setTextColor(getResources().getColor(R.color.pro_error));
        }
    }
}
