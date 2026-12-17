package com.subx.studio.core;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

public final class BatchTranslator {
    public interface Progress { void onBatch(int done, int total, int resumed); }
    private static final Pattern THINK_RE = Pattern.compile("<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRICT_LINE_RE = Pattern.compile("^\\s*\\[(\\d+)\\]\\s*(.+)$");

    public static String detectLanguage(List<SubtitleCue> cues) {
        int th = 0, ja = 0, ko = 0, zh = 0, en = 0, tot = 0;
        for (int i = 0; i < Math.min(cues.size(), 40); i++) {
            String t = cues.get(i).originalText; if (t == null) continue;
            for (int j = 0; j < t.length(); j++) {
                char c = t.charAt(j);
                if (c >= 0x0E00 && c <= 0x0E7F) { th++; tot++; }
                else if (c >= 0x3040 && c <= 0x30FF) { ja++; tot++; }
                else if (c >= 0xAC00 && c <= 0xD7AF) { ko++; tot++; }
                else if (c >= 0x4E00 && c <= 0x9FFF) { zh++; tot++; }
                else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) { en++; tot++; }
            }
        }
        if (tot == 0) return "อัตโนมัติ";
        if (th * 100 / tot >= 65) return "ไทย";
        if (ja >= 8) return "ญี่ปุ่น";
        if (ko >= 8) return "เกาหลี";
        if (zh * 100 / tot >= 35) return "จีน";
        if (en * 100 / tot >= 50) return "อังกฤษ";
        return "อัตโนมัติ";
    }

    public static List<String> parseKeys(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String p : raw.split("[\r\n,]+")) { String k = p.trim(); if (!k.isEmpty()) out.add(k); }
        return out;
    }

    private static String normalizeEndpoint(String rawUrl) {
        String u = rawUrl == null ? "" : rawUrl.trim();
        if (u.contains("api.groq.com/openai/v1")) u = "https://api.groq.com/openai/v1";
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u.endsWith("/chat/completions") ? u : u + "/chat/completions";
    }

    public static boolean translateAll(Context ctx, String checkpointKey, PrefsManager prefs,
                                       List<SubtitleCue> cues, AtomicBoolean cancelled, Progress cb) throws Exception {
        if (cues == null || cues.isEmpty()) return false;
        String detected = detectLanguage(cues);
        if ("ไทย".equals(detected)) return false;

        String prov = prefs.getActiveProvider();
        List<String> keys = parseKeys(prefs.getProviderApiKeys(prov));
        if (keys.isEmpty()) { prov = PrefsManager.PROVIDER_GROQ; keys = parseKeys(prefs.getProviderApiKeys(prov)); }
        if (keys.isEmpty()) return false;

        int resumed = (ctx != null && checkpointKey != null) ? CheckpointStore.loadInto(ctx, checkpointKey, cues) : 0;
        List<Integer> todo = new ArrayList<>();
        for (int i = 0; i < cues.size(); i++) if (cues.get(i).translatedText == null || cues.get(i).translatedText.trim().isEmpty()) todo.add(i);
        if (todo.isEmpty()) {
            if (ctx != null && checkpointKey != null) CheckpointStore.clear(ctx, checkpointKey);
            if (cb != null) cb.onBatch(cues.size(), cues.size(), resumed);
            return true;
        }

        String endpoint = normalizeEndpoint(prefs.getProviderBaseUrl(prov));
        String model = prefs.getProviderModel(prov).trim();
        String sysMem = prefs.getSystemMemory().trim();
        String customPrompt = prefs.getCustomPrompt().trim();
        int batchSize = Math.max(5, Math.min(15, prefs.getBatchSize())), keyIdx = 0;

        StringBuilder sysMsg = new StringBuilder("/no_think You are an expert Thai subtitle translator. Always translate into natural, conversational Thai. Output ONLY numbered lines in exact format: [1] Thai text. Never output reasoning, notes, or merge lines.");
        if (!sysMem.isEmpty()) sysMsg.append("\n\n[System Memory]:\n").append(sysMem);

        for (int s = 0; s < todo.size(); s += batchSize) {
            if (cancelled.get()) throw new InterruptedException("หยุดชั่วคราว (บันทึกจุดค้างไว้แล้ว)");
            int e = Math.min(todo.size(), s + batchSize), first = todo.get(s);
            StringBuilder prompt = new StringBuilder();
            if (first > 0) {
                prompt.append("บริบทก่อนหน้า (ห้ามแปลซ้ำ):\n");
                for (int c = Math.max(0, first - 2); c < first; c++) {
                    String p = cues.get(c).translatedText;
                    prompt.append("- ").append(p != null && !p.isEmpty() ? p : cues.get(c).originalText).append("\n");
                }
                prompt.append("\n");
            }
            if (!customPrompt.isEmpty()) prompt.append("คำสั่งเพิ่มเติม:\n").append(customPrompt).append("\n\n");
            prompt.append("ต้นฉบับภาษา").append(detected).append(" แปลเป็นไทยธรรมชาติ ตอบเฉพาะ [n] ข้อความไทย ให้ครบทุกบรรทัด:\n");
            for (int k = s; k < e; k++) prompt.append("[").append(k - s + 1).append("] ").append(cues.get(todo.get(k)).originalText.replace("\n", " ").trim()).append("\n");

            String reply = null; Exception lastErr = null;
            for (int a = 0; a < Math.max(keys.size(), 2); a++) {
                String k = keys.get((keyIdx + a) % keys.size());
                try { reply = callChat(endpoint, model, k, sysMsg.toString(), prompt.toString()); keyIdx = (keyIdx + a) % keys.size(); break; }
                catch (Exception ex) { lastErr = ex; Thread.sleep(700); }
            }
            if (reply == null) throw lastErr != null ? lastErr : new RuntimeException("แปลไม่สำเร็จ");

            String clean = THINK_RE.matcher(reply).replaceAll("").replaceAll("(?is)^.*</think>", "").trim();
            for (String line : clean.split("\r?\n")) {
                Matcher m = STRICT_LINE_RE.matcher(line);
                if (m.find()) {
                    int rel = Integer.parseInt(m.group(1)) - 1;
                    if (rel >= 0 && s + rel < e) cues.get(todo.get(s + rel)).translatedText = m.group(2).trim();
                }
            }
            if (ctx != null && checkpointKey != null) CheckpointStore.save(ctx, checkpointKey, cues);
            if (cb != null) cb.onBatch((cues.size() - todo.size()) + e, cues.size(), resumed);
        }
        if (ctx != null && checkpointKey != null) CheckpointStore.clear(ctx, checkpointKey);
        return true;
    }

    private static String callChat(String endpoint, String model, String apiKey, String sys, String usr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST"); conn.setConnectTimeout(20000); conn.setReadTimeout(60000); conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        JSONObject body = new JSONObject().put("model", model).put("temperature", 0.2)
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", sys))
                        .put(new JSONObject().put("role", "user").put("content", usr)));
        try (OutputStream os = conn.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder resp = new StringBuilder();
        if (is != null) try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) { String l; while ((l = br.readLine()) != null) resp.append(l); }
        if (code < 200 || code >= 300) throw new RuntimeException("HTTP " + code + ": " + resp);
        return new JSONObject(resp.toString()).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }
}
