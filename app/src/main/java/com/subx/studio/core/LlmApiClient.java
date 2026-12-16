package com.subx.studio.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class LlmApiClient {

    public static class ApiResult {
        public final boolean ok;
        public final int httpCode;
        public final String message;

        public ApiResult(boolean ok, int httpCode, String message) {
            this.ok = ok;
            this.httpCode = httpCode;
            this.message = message;
        }
    }

    public static ApiResult testConnection(String baseUrl, String model, String rawKeys) {
        return chatCompletion(baseUrl, model, rawKeys,
                "You are a concise assistant.", "Reply with OK only.");
    }

    public static ApiResult chatCompletion(String baseUrl, String model, String rawKeys,
                                           String systemPrompt, String userPrompt) {
        ApiKeyRotator rotator = new ApiKeyRotator(rawKeys);
        if (rotator.count() == 0) {
            return new ApiResult(false, 0, "กรุณาใส่ API Key อย่างน้อย 1 คีย์");
        }

        String endpoint = normalizeEndpoint(baseUrl);
        int maxAttempts = Math.max(1, rotator.count());
        ApiResult lastError = new ApiResult(false, 0, "Unknown error");

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String apiKey = rotator.nextKey();
            HttpURLConnection conn = null;
            try {
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);

                JSONObject payload = new JSONObject();
                payload.put("model", model);
                payload.put("temperature", 0.2);
                JSONArray messages = new JSONArray();
                messages.put(new JSONObject().put("role", "system").put("content", systemPrompt));
                messages.put(new JSONObject().put("role", "user").put("content", userPrompt));
                payload.put("messages", messages);

                byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyBytes);
                }

                int code = conn.getResponseCode();
                String respText = readStream(code >= 200 && code < 300
                        ? conn.getInputStream() : conn.getErrorStream());

                if (code >= 200 && code < 300) {
                    JSONObject json = new JSONObject(respText);
                    String content = json.getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message")
                            .optString("content", "OK")
                            .trim();
                    return new ApiResult(true, code, content);
                }

                lastError = new ApiResult(false, code, "HTTP " + code + ": " + trimMsg(respText));
                if (code != 429 && code != 401 && code != 403) {
                    break;
                }
            } catch (Exception e) {
                lastError = new ApiResult(false, 0, e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return lastError;
    }

    private static String normalizeEndpoint(String baseUrl) {
        String clean = baseUrl == null ? "" : baseUrl.trim();
        while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
        if (clean.endsWith("/chat/completions")) return clean;
        return clean + "/chat/completions";
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String trimMsg(String s) {
        if (s == null) return "";
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
