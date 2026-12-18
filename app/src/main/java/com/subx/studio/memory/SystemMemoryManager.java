package com.subx.studio.memory;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

public class SystemMemoryManager {
    public static class MemoryEntry {
        public String id, scope, category, content;
        public boolean enabled;
        public MemoryEntry(String id, String scope, String category, String content, boolean enabled) {
            this.id = id; this.scope = scope; this.category = category; this.content = content; this.enabled = enabled;
        }
    }

    public static class CompiledPromptResult {
        public final String prompt;
        public final List<String> omittedEntryIds;
        public CompiledPromptResult(String prompt, List<String> omittedEntryIds) {
            this.prompt = prompt; this.omittedEntryIds = omittedEntryIds;
        }
    }

    private final SharedPreferences prefs;
    public SystemMemoryManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences("subx_memory_store", Context.MODE_PRIVATE);
    }

    public List<MemoryEntry> getEntries() {
        List<MemoryEntry> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("entries", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new MemoryEntry(o.optString("id"), o.optString("scope", "Global"),
                    o.optString("category", "Context"), o.optString("content", ""), o.optBoolean("enabled", true)));
            }
        } catch (Exception ignored) {}
        return list;
    }

    public void saveEntries(List<MemoryEntry> entries) {
        try {
            JSONArray arr = new JSONArray();
            for (MemoryEntry e : entries) {
                JSONObject o = new JSONObject();
                o.put("id", e.id); o.put("scope", e.scope); o.put("category", e.category);
                o.put("content", e.content); o.put("enabled", e.enabled);
                arr.put(o);
            }
            prefs.edit().putString("entries", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** คัดเลือก Memory ตาม Scope และแจ้งเตือนหากเกิน context window (ห้ามตัดข้อความเงียบๆ) */
    public CompiledPromptResult compileForTranslation(String activeScope, int maxCharsBudget) {
        StringBuilder sb = new StringBuilder();
        List<String> omitted = new ArrayList<>();
        for (MemoryEntry e : getEntries()) {
            if (!e.enabled) continue;
            if (!"Global".equalsIgnoreCase(e.scope) && !e.scope.equalsIgnoreCase(activeScope)) continue;
            String block = "[" + e.category + "] " + e.content + "\n";
            if (sb.length() + block.length() > maxCharsBudget) {
                omitted.add(e.id);
            } else {
                sb.append(block);
            }
        }
        return new CompiledPromptResult(sb.toString().trim(), omitted);
    }
}
