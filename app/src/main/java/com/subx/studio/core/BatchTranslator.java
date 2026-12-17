package com.subx.studio.core;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BatchTranslator {
    public interface Progress { void onBatch(int done, int total, int resumed); }
    private static final Pattern LINE_RE = Pattern.compile("^\\s*\\[?(\\d+)\\]?[:.)\\-\\s]+(.+)$");

    public static List<String> parseKeys(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String p : raw.split("[\r\n,]+")) {
            String k = p.trim();
            if (!k.isEmpty()) out.add(k);
        }
        return out;
    }

    public static boolean translateAll(Context ctx, String checkpointKey, PrefsManager prefs,
                                       List<SubtitleCue> cues, AtomicBoolean cancelled, Progress cb) throws Exception {
        String prov = prefs.getActiveProvider();
        List<String> keys = parseKeys(prefs.getProviderApiKeys(prov));
        if (keys.isEmpty() || cues.isEmpty()) return false;

        int resumed = (ctx != null && checkpointKey != null) ? CheckpointStore.loadInto(ctx, checkpointKey, cues) : 0;
        List<Integer> todo = new ArrayList<>();
        for (int i = 0; i < cues.size(); i++) {
            String th = cues.get(i).translatedText;
            if (th == null || th.trim().isEmpty()) todo.add(i);
        }
        if (todo.isEmpty()) {
            if (ctx != null && checkpointKey != null) CheckpointStore.clear(ctx, checkpointKey);
            if (cb != null) cb.onBatch(cues.size(), cues.size(), resumed);
            return true;
        }

        String baseUrl = prefs.getProviderBaseUrl(prov).trim();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        String endpoint = baseUrl.endsWith("/chat/completions") ? baseUrl : baseUrl + "/chat/completions";
        String model = prefs.getProviderModel(prov).trim();
        int batchSize = Math.max(5, Math.min(30, prefs.getBatchSize()));
        int keyIdx = 0;

        for (int s = 0; s < todo.size(); s += batchSize) {
            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว (บันทึกจุดค้างไว้แล้ว)");
            int e = Math.min(todo.size(), s + batchSize);
            StringBuilder prompt = new StringBuilder("แปลบทพูดต่อไปนี้เป็นภาษาไทยให้เป็นธรรมชาติ รักษาเลขบรรทัดเดิม [n] ห้ามข้ามบรรทัด:\n");
            for (int k = s; k < e; k++) {
                SubtitleCue c = cues.get(todo.get(k));
                prompt.append("[").append(k - s + 1).append("] ")
                      .append(c.originalText.replace("\n", " ")).append("\n");
            }

            String reply = null;
            Exception lastErr = null;
            for (int attempt = 0; attempt < Math.max(keys.size(), 2); attempt++) {
                String apiKey = keys.get((keyIdx + attempt) % keys.size());
                try {
                    reply = callChat(endpoint, model, apiKey, prompt.toString());
                    keyIdx = (keyIdx + attempt) % keys.size();
                    break;
                } catch (Exception ex) {
                    lastErr = ex;
                    Thread.sleep(600);
                }
            }
            if (reply == null) throw lastErr != null ? lastErr : new RuntimeException("แปลไม่สำเร็จ");

            for (String line : reply.split("\r?\n")) {
                Matcher m = LINE_RE.matcher(line);
                if (m.find()) {
                    int rel = Integer.parseInt(m.group(1)) - 1;
                    if (rel >= 0 && s + rel < e) {
                        cues.get(todo.get(s + rel)).translatedText = m.group(2).trim();
                    }
                }
            }
            if (ctx != null && checkpointKey != null) CheckpointStore.save(ctx, checkpointKey, cues);
            int doneTotal = (cues.size() - todo.size()) + e;
            if (cb != null) cb.onBatch(doneTotal, cues.size(), resumed);
        }
        if (ctx != null && checkpointKey != null) CheckpointStore.clear(ctx, checkpointKey);
        return true;
    }

    private static String callChat(String endpoint, String model, String apiKey, String userPrompt) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("temperature", 0.3);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", "You are a professional Thai subtitle translator. Output ONLY numbered Thai lines matching input [1], [2], ..."));
        msgs.put(new JSONObject().put("role", "user").put("content", userPrompt));
        body.put("messages", msgs);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder resp = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String l; while ((l = br.readLine()) != null) resp.append(l);
            }
        }
        if (code < 200 || code >= 300) throw new RuntimeException("HTTP " + code + ": " + resp);
        JSONObject j = new JSONObject(resp.toString());
        return j.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }
}
