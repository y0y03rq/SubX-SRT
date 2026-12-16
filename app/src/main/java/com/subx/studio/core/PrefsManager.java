package com.subx.studio.core;

import android.content.Context;
import android.content.SharedPreferences;

public class PrefsManager {
    private static final String PREF_NAME = "subx_studio_prefs";
    private final SharedPreferences prefs;

    public PrefsManager(Context ctx) {
        this.prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public void setVadThreshold(float v) { prefs.edit().putFloat("vad_t", v).apply(); }
    public float getVadThreshold() { return prefs.getFloat("vad_t", 0.50f); }

    public void setProvider(String p) { prefs.edit().putString("translator_provider", p).apply(); }
    public String getProvider() { return prefs.getString("translator_provider", "Qwen"); }

    public void setModelName(String m) { prefs.edit().putString("translator_model", m).apply(); }
    public String getModelName() { return prefs.getString("translator_model", "qwen-plus"); }

    public void setApiKeysRaw(String keys) { prefs.edit().putString("api_keys_raw", keys).apply(); }
    public String getApiKeysRaw() { return prefs.getString("api_keys_raw", ""); }

    public void setThaiNaturalizer(boolean enabled) { prefs.edit().putBoolean("thai_naturalizer", enabled).apply(); }
    public boolean isThaiNaturalizer() { return prefs.getBoolean("thai_naturalizer", true); }

    public void setAutoResume(boolean enabled) { prefs.edit().putBoolean("auto_resume_checkpoint", enabled).apply(); }
    public boolean isAutoResume() { return prefs.getBoolean("auto_resume_checkpoint", true); }
}
