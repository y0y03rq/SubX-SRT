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
        List<String> chunkErrors = new ArrayList<>();
        try {
            for (int i = 0; i < chunks.size() && !cancelled.get(); i++) {
                GroqCloudAsrClient.AudioChunk ch = chunks.get(i);
                try {
                    List<SubtitleCue> part = callWithRetry(ch.file, model, keys, store, ch.offsetMs);
                    if (part == null || part.isEmpty()) {
                        chunkErrors.add("ท่อน " + (i + 1) + ": Gemini ตอบกลับแต่ไม่มีข้อความ SRT");
                    } else {
                        allCues.addAll(part);
                    }
                } catch (Exception chunkErr) {
                    String detail = chunkErr.getMessage() == null ? chunkErr.getClass().getSimpleName() : chunkErr.getMessage();
                    chunkErrors.add("ท่อน " + (i + 1) + ": " + detail);
                }
                if (cb != null) cb.onChunkProgress(i + 1, chunks.size());
                if (cancelled.get()) break;
            }
            if (cancelled.get()) return allCues;
            if (!chunkErrors.isEmpty()) {
                String detail = chunkErrors.get(0);
                if (chunkErrors.size() > 1) detail += " (และอีก " + (chunkErrors.size() - 1) + " ท่อน)";
                throw new IllegalStateException("Gemini Fallback ทำงานไม่ครบ: " + detail
                    + " — ไม่ส่งออก SRT บางส่วนเพื่อป้องกันซับขาด");
            }
            if (allCues.isEmpty()) {
                throw new IllegalStateException("Gemini Fallback ไม่พบข้อความในทุกท่อน กรุณาตรวจสอบแทร็กเสียง ภาษา และโมเดล");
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
        long[] waits = { 1500L, 3500L };
        for (int attempt = 0; attempt < waits.length; attempt++) {
            for (String rawKey : keys) {
                String key = rawKey.trim();
                if (key.isEmpty()) continue;
                try {
                    return callGeminiAudioChunk(audioFile, model, key, store, offsetMs);
                } catch (Exception e) {
                    lastErr = e;
                    if (String.valueOf(e.getMessage()).contains("GEMINI_BLOCKED")) throw e;
                }
            }
            if (attempt + 1 < waits.length) {
                try { Thread.sleep(waits[attempt]); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("ยกเลิกการรอ Gemini Retry", interrupted);
                }
            }
        }
        throw (lastErr != null ? lastErr : new IllegalStateException("Gemini Fallback ไม่สำเร็จ: ไม่พบ API Key ที่ใช้งานได้"));
    }

    private static List<SubtitleCue> callGeminiAudioChunk(
            File audioFile, String model, String apiKey, V2Store store, long offsetMs
    ) throws Exception {
        byte[] audioBytes = readFileBytes(audioFile);
        String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);

        String style = (store.customPrompt != null && !store.customPrompt.trim().isEmpty()) ? store.customPrompt.trim() : V2Store.DEFAULT_PROMPT;
        String prompt = "ถอดเสียงและแปลเป็นภาษาไทยล้วน 100% ภาษาพูดธรรมชาติ ตรงอารมณ์และบริบทฉาก 18+ ห้ามแปลแข็ง ห้ามมีอักษรญี่ปุ่นหลุด\n" + style + "\n"
            + "ส่งผลลัพธ์กลับมาเป็นรูปแบบ SRT เท่านั้น (เริ่มเวลาที่ 00:00:00,000 ของคลิปนี้) ห้ามใส่คำอธิบายหรือ Markdown\n"
            + (store.sceneContext != null && !store.sceneContext.trim().isEmpty() ? "บริบทเพิ่มเติม: " + store.sceneContext.trim() : "");

        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", prompt));
        parts.put(new JSONObject().put("inlineData", new JSONObject()
            .put("mimeType", "audio/mp4")
            .put("data", b64)));

        JSONObject body = new JSONObject();
        body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
        body.put("generationConfig", new JSONObject().put("temperature", 0.25));
        JSONArray sf = new JSONArray();
        for (String cat : new String[]{"HARM_CATEGORY_HARASSMENT","HARM_CATEGORY_HATE_SPEECH","HARM_CATEGORY_SEXUALLY_EXPLICIT","HARM_CATEGORY_DANGEROUS_CONTENT"}) sf.put(new JSONObject().put("category", cat).put("threshold", "BLOCK_NONE"));
        body.put("safetySettings", sf);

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
        JSONArray cands = obj.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) throw new IllegalStateException("GEMINI_BLOCKED");
        JSONObject cont = cands.getJSONObject(0).optJSONObject("content");
        JSONArray pArr = cont != null ? cont.optJSONArray("parts") : null;
        if (pArr == null || pArr.length() == 0) throw new IllegalStateException("GEMINI_BLOCKED");
        String srtText = pArr.getJSONObject(0).optString("text", "");
        if (srtText.trim().isEmpty()) throw new IllegalStateException("GEMINI_BLOCKED");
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
