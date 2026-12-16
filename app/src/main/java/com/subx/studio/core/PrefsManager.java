package com.subx.studio.core;

import android.content.Context;
import android.content.SharedPreferences;

public class PrefsManager {
    public static final String PROVIDER_QWEN = "qwen";
    public static final String PROVIDER_GROQ = "groq";
    public static final String PROVIDER_GEMINI = "gemini";
    public static final String PROVIDER_OPENAI = "openai";

    private static final String PREF_NAME = "subx_studio_prefs";
    private final SharedPreferences prefs;

    public PrefsManager(Context ctx) {
        this.prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public void setActiveProvider(String provider) { prefs.edit().putString("active_provider", provider).apply(); }
    public String getActiveProvider() { return prefs.getString("active_provider", PROVIDER_QWEN); }

    public void setProviderApiKeys(String provider, String rawKeys) {
        prefs.edit().putString("api_keys_" + provider, rawKeys).apply();
    }
    public String getProviderApiKeys(String provider) {
        return prefs.getString("api_keys_" + provider, "");
    }

    public void setProviderBaseUrl(String provider, String url) {
        prefs.edit().putString("base_url_" + provider, url).apply();
    }
    public String getProviderBaseUrl(String provider) {
        return prefs.getString("base_url_" + provider, defaultBaseUrl(provider));
    }

    public void setProviderModel(String provider, String model) {
        prefs.edit().putString("model_" + provider, model).apply();
    }
    public String getProviderModel(String provider) {
        return prefs.getString("model_" + provider, defaultModel(provider));
    }

    public static String defaultBaseUrl(String provider) {
        if (PROVIDER_GROQ.equals(provider)) return "https://api.groq.com/openai/v1";
        if (PROVIDER_GEMINI.equals(provider)) return "https://generativelanguage.googleapis.com/v1beta/openai";
        if (PROVIDER_OPENAI.equals(provider)) return "https://api.openai.com/v1";
        return "https://dashscope-intl.aliyuncs.com/compatible-mode/v1";
    }

    public static String defaultModel(String provider) {
        if (PROVIDER_GROQ.equals(provider)) return "llama-3.3-70b-versatile";
        if (PROVIDER_GEMINI.equals(provider)) return "gemini-2.5-flash";
        if (PROVIDER_OPENAI.equals(provider)) return "gpt-4o-mini";
        return "qwen-plus";
    }

    public void setBatchSize(int v) { prefs.edit().putInt("batch_size", Math.max(1, v)).apply(); }
    public int getBatchSize() { return prefs.getInt("batch_size", 20); }

    public void setContextLines(int v) { prefs.edit().putInt("context_lines", Math.max(0, v)).apply(); }
    public int getContextLines() { return prefs.getInt("context_lines", 3); }

    public void setThaiNaturalizer(boolean enabled) { prefs.edit().putBoolean("thai_naturalizer", enabled).apply(); }
    public boolean isThaiNaturalizer() { return prefs.getBoolean("thai_naturalizer", true); }

    public void setAutoResume(boolean enabled) { prefs.edit().putBoolean("auto_resume_checkpoint", enabled).apply(); }
    public boolean isAutoResume() { return prefs.getBoolean("auto_resume_checkpoint", true); }

    public void setVadEngine(String engine) { prefs.edit().putString("vad_engine", engine).apply(); }
    public String getVadEngine() { return prefs.getString("vad_engine", "silero"); }

    public void setVadThreshold(float v) { prefs.edit().putFloat("vad_t", v).apply(); }
    public float getVadThreshold() { return prefs.getFloat("vad_t", 0.50f); }

    public void setMinSilenceMs(int ms) { prefs.edit().putInt("min_silence_ms", Math.max(100, ms)).apply(); }
    public int getMinSilenceMs() { return prefs.getInt("min_silence_ms", 500); }

    public void setMaxSegmentSec(int sec) { prefs.edit().putInt("max_segment_sec", Math.max(3, sec)).apply(); }
    public int getMaxSegmentSec() { return prefs.getInt("max_segment_sec", 15); }

    public void setCpuThreads(int t) { prefs.edit().putInt("cpu_threads", Math.max(1, Math.min(8, t))).apply(); }
    public int getCpuThreads() { return prefs.getInt("cpu_threads", 4); }
}
