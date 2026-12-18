package com.subx.studio.translate;

import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class TranslationEngine {
    public static class Config {
        public String baseUrl, apiKey, model;
        public String sourceLang = "auto", targetLang = "Thai";
        public String systemPrompt = "";
        public int batchSize = 20;
    }

    public static class TranslationResult {
        public int translatedCount;
        public int missingCount;
        public boolean isPartialWarning() { return missingCount > 0; }
    }

    /** แปลแบบ Batch และตรวจสอบ Mapping ด้วย Cue ID เพื่อไม่ให้ข้อความสลับลำดับ */
    public TranslationResult translateCues(List<SubtitleCue> cues, Config cfg) throws Exception {
        TranslationResult res = new TranslationResult();
        for (int i = 0; i < cues.size(); i += cfg.batchSize) {
            List<SubtitleCue> batch = cues.subList(i, Math.min(i + cfg.batchSize, cues.size()));
            Map<Integer, String> mapped = callLlmBatch(batch, cfg);
            for (SubtitleCue cue : batch) {
                String tr = mapped.get(cue.cueId);
                if (tr != null && !tr.trim().isEmpty()) {
                    cue.translatedText = tr.trim();
                    res.translatedCount++;
                } else {
                    res.missingCount++;
                }
            }
        }
        return res;
    }

    private Map<Integer, String> callLlmBatch(List<SubtitleCue> batch, Config cfg) throws Exception {
        JSONArray inputArr = new JSONArray();
        for (SubtitleCue c : batch) {
            JSONObject o = new JSONObject();
            o.put("id", c.cueId);
            o.put("text", c.originalText);
            inputArr.put(o);
        }

        JSONObject payload = new JSONObject();
        payload.put("model", cfg.model);
        JSONArray msgs = new JSONArray();
        String sys = "Translate subtitles from " + cfg.sourceLang + " to " + cfg.targetLang
            + ". Return ONLY a JSON array of objects [{\"id\": <cueId>, \"text\": \"<translated>\"}]. Preserve exact IDs.\n"
            + (cfg.systemPrompt != null ? cfg.systemPrompt : "");
        msgs.put(new JSONObject().put("role", "system").put("content", sys));
        msgs.put(new JSONObject().put("role", "user").put("content", inputArr.toString()));
        payload.put("messages", msgs);

        HttpURLConnection conn = (HttpURLConnection) new URL(cfg.baseUrl).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
        }

        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while (is != null && (n = is.read(buf)) > 0) bos.write(buf, 0, n);
        String body = bos.toString(StandardCharsets.UTF_8.name());
        if (code < 200 || code >= 300) throw new IllegalStateException("Translation HTTP " + code);

        Map<Integer, String> out = new HashMap<>();
        JSONObject root = new JSONObject(body);
        String content = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim();
        int s = content.indexOf('['), e = content.lastIndexOf(']');
        if (s >= 0 && e > s) {
            JSONArray arr = new JSONArray(content.substring(s, e + 1));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                out.put(item.getInt("id"), item.optString("text", ""));
            }
        }
        return out;
    }
}
