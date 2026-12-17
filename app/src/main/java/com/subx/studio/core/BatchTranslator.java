package com.subx.studio.core;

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
    public interface Progress { void onBatch(int done, int total); }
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

    public static boolean translateAll(PrefsManager prefs, List<SubtitleCue> cues,
                                       AtomicBoolean cancelled, Progress cb) throws Exception {
        String prov = prefs.getActiveProvider();
        List<String> keys = parseKeys(prefs.getProviderApiKeys(prov));
        if (keys.isEmpty() || cues.isEmpty()) return false;

        String baseUrl = prefs.getProviderBaseUrl(prov).trim();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        String endpoint = baseUrl.endsWith("/chat/completions") ? baseUrl : baseUrl + "/chat/completions";
        String model = prefs.getProviderModel(prov).trim();
        int batchSize = Math.max(5, Math.min(30, prefs.getBatchSize()));
        int keyIdx = 0;

        for (int start = 0; start < cues.size(); start += batchSize) {
            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            int end = Math.min(cues.size(), start + batchSize);
            StringBuilder prompt = new StringBuilder("แปลบทพูดต่อไปนี้เป็นภาษาไทยให้เป็นธรรมชาติ รักษาเลขบรรทัดเดิม [n] ห้ามข้ามบรรทัด:\n");
            for (int i = start; i < end; i++) {
                prompt.append("[").append(i - start + 1).append("] ")
                      .append(cues.get(i).originalText.replace("\n", " ")).append("\n");
            }

            String reply = null;
            Exception lastErr = null;
            for (int attempt = 0; attempt < Math.max(keys.size(), 2); attempt++) {
                String apiKey = keys.get((keyIdx + attempt) % keys.size());
                try {
                    reply = callChat(endpoint, model, apiKey, prompt.toString());
                    keyIdx = (keyIdx + attempt) % keys.size();
                    break;
                } catch (Exception e) {
                    lastErr = e;
                    Thread.sleep(600);
                }
            }
            if (reply == null) throw lastErr != null ? lastErr : new RuntimeException("แปลไม่สำเร็จ");

            for (String line : reply.split("\r?\n")) {
                Matcher m = LINE_RE.matcher(line);
                if (m.find()) {
                    int idx = Integer.parseInt(m.group(1)) - 1;
                    if (idx >= 0 && start + idx < end) {
                        cues.get(start + idx).translatedText = m.group(2).trim();
                    }
                }
            }
            if (cb != null) cb.onBatch(end, cues.size());
        }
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
        msgs.put(new JSONObject().put("role", "system").put("content", "You are a professional Thai subtitle translator. Output ONLY numbered Thai lines matching input,, ..."));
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
