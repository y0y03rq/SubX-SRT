package com.subx.studio.transcribe;

import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CustomAsrEngine {
    public static class Config {
        public String endpointUrl, apiKey, modelName, language;
        public Map<String, String> customHeaders;
        public String responseSegmentsPath = "segments", responseTextField = "text";
    }

    public List<SubtitleCue> transcribeAudioFile(File audioFile, Config cfg) throws Exception {
        String boundary = "----SubX" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(cfg.endpointUrl).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(180_000);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (cfg.apiKey != null && !cfg.apiKey.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
        if (cfg.customHeaders != null) for (Map.Entry<String, String> e : cfg.customHeaders.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());

        try (DataOutputStream out = new DataOutputStream(conn.getOutputStream())) {
            writeField(out, boundary, "model", cfg.modelName != null ? cfg.modelName : "whisper-1");
            writeField(out, boundary, "response_format", "verbose_json");
            if (cfg.language != null && !cfg.language.isEmpty() && !"auto".equalsIgnoreCase(cfg.language)) {
                writeField(out, boundary, "language", cfg.language);
            }
            out.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + audioFile.getName() + "\"\r\nContent-Type: audio/wav\r\n\r\n");
            try (FileInputStream fis = new FileInputStream(audioFile)) {
                byte[] buf = new byte[8192]; int n;
                while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            }
            out.writeBytes("\r\n--" + boundary + "--\r\n");
        }
        int code = conn.getResponseCode();
        String body = readAll(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        if (code < 200 || code >= 300) throw new IllegalStateException("Custom ASR HTTP " + code + ": " + body);

        List<SubtitleCue> cues = new ArrayList<>();
        JSONObject root = new JSONObject(body);
        JSONArray segs = root.optJSONArray(cfg.responseSegmentsPath);
        if (segs != null) {
            for (int i = 0; i < segs.length(); i++) {
                JSONObject s = segs.getJSONObject(i);
                long st = (long) (s.optDouble("start", 0.0) * 1000.0);
                long en = (long) (s.optDouble("end", (st / 1000.0) + 2.0) * 1000.0);
                String txt = s.optString(cfg.responseTextField, "").trim();
                if (!txt.isEmpty()) cues.add(new SubtitleCue(cues.size() + 1, st, en, txt, ""));
            }
        } else if (root.has(cfg.responseTextField)) {
            String txt = root.optString(cfg.responseTextField, "").trim();
            if (!txt.isEmpty()) cues.add(new SubtitleCue(1, 0L, 5000L, txt, ""));
        }
        return cues;
    }

    private void writeField(DataOutputStream out, String b, String k, String v) throws Exception {
        out.writeBytes("--" + b + "\r\nContent-Disposition: form-data; name=\"" + k + "\"\r\n\r\n");
        out.write(v.getBytes(StandardCharsets.UTF_8));
        out.writeBytes("\r\n");
    }

    private String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toString(StandardCharsets.UTF_8.name());
    }
}
