package com.subx.studio.v2;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class GeminiDirectTranslateClient {

    public static List<SubtitleCue> transcribeAndTranslate(
            Context ctx, Uri mediaUri, V2Store store, AtomicBoolean cancelled,
            GroqCloudAsrClient.ChunkCallback cb
    ) throws Exception {
        V2Store.AiProfile gem = store.findProfile("gemini");
        if (gem == null || gem.apiKey == null || gem.apiKey.trim().isEmpty()) {
            throw new IllegalStateException("กรุณาใส่ Google Gemini API Key ในหน้าตั้งค่าก่อน");
        }
        String model = (gem.model == null || gem.model.trim().isEmpty()) ? "gemini-3.5-flash-lite" : gem.model.trim();
        String[] keys = gem.apiKey.split(",");

        List<GroqCloudAsrClient.AudioChunk> chunks = GroqCloudAsrClient.extractAudioChunks(ctx, mediaUri, 4 * 60 * 1_000_000L);
        List<SubtitleCue> allCues = new ArrayList<>();
        try {
            for (int i = 0; i < chunks.size() && !cancelled.get(); i++) {
                if (cb != null) cb.onChunkProgress(i + 1, chunks.size());
                GroqCloudAsrClient.AudioChunk ch = chunks.get(i);
                List<SubtitleCue> part = callWithRetry(ch.file, model, keys, store, ch.offsetMs);
                allCues.addAll(part);
            }
            SrtAutoRepair.repairCues(allCues);
            return allCues;
        } finally {
            for (GroqCloudAsrClient.AudioChunk ch : chunks) {
                if (ch.file != null && ch.file.exists()) ch.file.delete();
            }
        }
    }

    private static List<SubtitleCue> callWithRetry(File audioFile, String model, String[] keys, V2Store store, long offsetMs) throws Exception {
        Exception lastErr = null;
        long[] waits = { 3000L, 6000L, 10000L };
        for (int attempt = 0; attempt < waits.length; attempt++) {
            for (String rawKey : keys) {
                String key = rawKey.trim();
                if (key.isEmpty()) continue;
                try {
                    return callGeminiAudioChunk(audioFile, model, key, store, offsetMs);
                } catch (Exception e) {
                    lastErr = e;
                    try { Thread.sleep(waits[attempt]); } catch (InterruptedException ignored) {}
                }
            }
        }
        throw (lastErr != null ? lastErr : new IllegalStateException("Gemini Live Translate ไม่สำเร็จ"));
    }

    private static List<SubtitleCue> callGeminiAudioChunk(
            File audioFile, String model, String apiKey, V2Store store, long offsetMs
    ) throws Exception {
        byte[] audioBytes = readFileBytes(audioFile);
        String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);

        String prompt = "ถอดเสียงพูดจากไฟล์เสียงนี้และแปลเป็นภาษาไทยที่ลื่นไหล เป็นธรรมชาติ ตรงบริบทและน้ำเสียง\n"
            + "ส่งผลลัพธ์กลับมาเป็นรูปแบบ SRT เท่านั้น (เริ่มเวลาที่ 00:00:00,000 ของคลิปนี้) ห้ามใส่คำอธิบายหรือ Markdown\n"
            + (store.sceneContext != null && !store.sceneContext.trim().isEmpty() ? "บริบทเพิ่มเติม: " + store.sceneContext.trim() : "");

        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", prompt));
        parts.put(new JSONObject().put("inlineData", new JSONObject()
            .put("mimeType", "audio/mp4")
            .put("data", b64)));

        JSONObject body = new JSONObject();
        body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
        body.put("generationConfig", new JSONObject().put("temperature", 0.2));

        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + apiKey;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(120_000);
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String resp = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        if (code < 200 || code >= 300) throw new IllegalStateException("Gemini Live HTTP " + code + ": " + resp);

        JSONObject obj = new JSONObject(resp);
        String srtText = obj.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
        srtText = srtText.replaceAll("```srt|```", "").trim();

        List<SubtitleCue> parsed = V2Store.parseSrt(srtText);
        for (SubtitleCue c : parsed) {
            c.startMs += offsetMs;
            c.endMs += offsetMs;
            c.translatedText = c.originalText;
        }
        return parsed;
    }

    private static byte[] readFileBytes(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[32768]; int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (BufferedInputStream bis = new BufferedInputStream(is)) {
            byte[] buf = new byte[8192]; int n;
            while ((n = bis.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
