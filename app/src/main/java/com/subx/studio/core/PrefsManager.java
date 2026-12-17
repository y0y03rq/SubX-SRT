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

    public PrefsManager(Context ctx) { this.prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE); }

    public void setActiveProvider(String p) { prefs.edit().putString("active_provider", p).apply(); }
    public String getActiveProvider() { return prefs.getString("active_provider", PROVIDER_QWEN); }

    public void setProviderApiKeys(String p, String k) { prefs.edit().putString("api_keys_" + p, k).apply(); }
    public String getProviderApiKeys(String p) { return prefs.getString("api_keys_" + p, ""); }

    public void setProviderBaseUrl(String p, String u) { prefs.edit().putString("base_url_" + p, u).apply(); }
    public String getProviderBaseUrl(String p) { return prefs.getString("base_url_" + p, defaultBaseUrl(p)); }

    public void setProviderModel(String p, String m) { prefs.edit().putString("model_" + p, m).apply(); }
    public String getProviderModel(String p) { return prefs.getString("model_" + p, defaultModel(p)); }

    public static String defaultBaseUrl(String p) {
        if (PROVIDER_GROQ.equals(p)) return "https://api.groq.com/openai/v1";
        if (PROVIDER_GEMINI.equals(p)) return "https://generativelanguage.googleapis.com/v1beta/openai";
        if (PROVIDER_OPENAI.equals(p)) return "https://api.openai.com/v1";
        return "https://api.groq.com/openai/v1";
    }

    public static String defaultModel(String p) {
        if (PROVIDER_GROQ.equals(p)) return "qwen/qwen3.8-27b";
        if (PROVIDER_GEMINI.equals(p)) return "gemini-2.5-flash";
        if (PROVIDER_OPENAI.equals(p)) return "gpt-4o-mini";
        return "qwen/qwen3.8-27b";
    }

    public void setSystemMemory(String v) { prefs.edit().putString("system_memory", v == null ? "" : v).apply(); }
    public String getSystemMemory() { return prefs.getString("system_memory", ""); }

    public void setCustomPrompt(String v) { prefs.edit().putString("custom_prompt", v == null ? "" : v).apply(); }
    public String getCustomPrompt() { return prefs.getString("custom_prompt", ""); }

    public void setCustomAsrUrl(String v) { prefs.edit().putString("custom_asr_url", v == null ? "" : v.trim()).apply(); }
    public String getCustomAsrUrl() { return prefs.getString("custom_asr_url", "https://api.groq.com/openai/v1/audio/transcriptions"); }

    public void setCustomAsrModel(String v) { prefs.edit().putString("custom_asr_model", v == null ? "" : v.trim()).apply(); }
    public String getCustomAsrModel() { return prefs.getString("custom_asr_model", "whisper-large-v3-turbo"); }

    public void setCustomAsrKey(String v) { prefs.edit().putString("custom_asr_key", v == null ? "" : v).apply(); }
    public String getCustomAsrKey() { return prefs.getString("custom_asr_key", ""); }

    public void setBatchSize(int v) { prefs.edit().putInt("batch_size", Math.max(1, v)).apply(); }
    public int getBatchSize() { return prefs.getInt("batch_size", 15); }
    public void setContextLines(int v) { prefs.edit().putInt("context_lines", Math.max(0, v)).apply(); }
    public int getContextLines() { return prefs.getInt("context_lines", 3); }
    public void setThaiNaturalizer(boolean e) { prefs.edit().putBoolean("thai_naturalizer", e).apply(); }
    public boolean isThaiNaturalizer() { return prefs.getBoolean("thai_naturalizer", true); }
    public void setAutoResume(boolean e) { prefs.edit().putBoolean("auto_resume_checkpoint", e).apply(); }
    public boolean isAutoResume() { return prefs.getBoolean("auto_resume_checkpoint", true); }
    public void setVadEngine(String e) { prefs.edit().putString("vad_engine", e).apply(); }
    public String getVadEngine() { return prefs.getString("vad_engine", "silero"); }
    public void setVadThreshold(float v) { prefs.edit().putFloat("vad_t", v).apply(); }
    public float getVadThreshold() { return prefs.getFloat("vad_t", 0.50f); }
    public void setMinSilenceMs(int ms) { prefs.edit().putInt("min_silence_ms", Math.max(100, ms)).apply(); }
    public int getMinSilenceMs() { return prefs.getInt("min_silence_ms", 500); }
    public void setMaxSegmentSec(int s) { prefs.edit().putInt("max_segment_sec", Math.max(3, s)).apply(); }
    public int getMaxSegmentSec() { return prefs.getInt("max_segment_sec", 15); }
    public void setCpuThreads(int t) { prefs.edit().putInt("cpu_threads", Math.max(1, Math.min(8, t))).apply(); }
    public int getCpuThreads() { return prefs.getInt("cpu_threads", 4); }
}
