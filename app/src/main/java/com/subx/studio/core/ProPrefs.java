package com.subx.studio.core;

import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Per-provider translation settings for the Pro UI (SharedPreferences "subx_pro_prefs").
 *
 * Before: ONE "model" key shared by every provider, defaulting to llama-3.3-70b-versatile, which
 * Groq shut down for self-serve accounts on 2026-08-16, and which was also sent to Gemini
 * when the user switched provider. Now each provider has its own model + a retired-model guard.
 */
public final class ProPrefs {
    public static final String FILE = "subx_pro_prefs";

    public static final String GROQ = "groq";
    public static final String GEMINI = "gemini";
    public static final String CUSTOM = "custom";

    private static final String URL_GROQ = "https://api.groq.com/openai/v1/chat/completions";
    private static final String URL_GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";

    /** Model ids that Groq has announced as retired; never send them, fall back to the default. */
    private static final Set<String> RETIRED = new HashSet<>(Arrays.asList(
            "llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen/qwen3-32b",
            "qwen/qwen3.6-27b", "meta-llama/llama-4-scout-17b-16e-instruct"));

    private ProPrefs() {}

    public static String provider(SharedPreferences p) {
        String v = p.getString("provider", GROQ);
        return v == null || v.trim().isEmpty() ? GROQ : v.trim();
    }

    public static String defaultModel(String provider) {
        if (GEMINI.equals(provider)) return "gemini-2.5-flash";
        return "openai/gpt-oss-120b";   // Groq production model; also a sane default for "custom"
    }

    public static String model(SharedPreferences p, String provider) {
        String v = p.getString("model_" + provider, "");
        v = v == null ? "" : v.trim();
        if (v.isEmpty() || RETIRED.contains(v)) return defaultModel(provider);
        return v;
    }

    public static void setModel(SharedPreferences p, String provider, String model) {
        p.edit().putString("model_" + provider, model == null ? "" : model.trim()).apply();
    }

    public static String customBaseUrl(SharedPreferences p) {
        String v = p.getString("custom_base_url", "");
        return v == null ? "" : v.trim();
    }

    public static void setCustomBaseUrl(SharedPreferences p, String url) {
        p.edit().putString("custom_base_url", url == null ? "" : url.trim()).apply();
    }

    /** Full chat-completions endpoint for the provider. */
    public static String endpoint(SharedPreferences p, String provider) {
        if (GEMINI.equals(provider)) return URL_GEMINI;
        if (CUSTOM.equals(provider)) {
            String u = customBaseUrl(p);
            if (!u.isEmpty()) {
                while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
                return u.endsWith("/chat/completions") ? u : u + "/chat/completions";
            }
        }
        return URL_GROQ;
    }
}
