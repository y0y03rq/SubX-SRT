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

        List<GroqCloudAsrClient.AudioChunk> chunks = GroqCloudAsrClient.extractAudioChunks(ctx, mediaUri, 60 * 1_000_000L);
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
                    List<SubtitleCue> result = callGeminiAudioChunk(audioFile, model, key, store, offsetMs);
                    if (result == null || result.isEmpty()) { lastErr = new IllegalStateException("Gemini ส่งข้อความกลับมาแต่ไม่พบ timecode/SRT ที่อ่านได้"); continue; }
                    return result;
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

        String style = sanitizeGeminiStyle(store.customPrompt);
        String prompt = "งาน: ถอดเสียงภาษาญี่ปุ่นจากไฟล์เสียงที่แนบ แล้วแปลบทสนทนาเป็นภาษาไทยที่เป็นธรรมชาติ ตรงความหมาย น้ำเสียง และบริบท ห้ามเดาคำที่ฟังไม่ชัด\n"
            + style + "\n"
            + (store.sceneContext != null && !store.sceneContext.trim().isEmpty() ? "บริบทเพิ่มเติม: " + store.sceneContext.trim() + "\n" : "")
            + "ข้อกำหนดผลลัพธ์สำคัญที่สุด: ส่งออกเป็น SRT มาตรฐานเท่านั้น ห้ามใช้รูปแบบ [1] หรือเลขบรรทัดแบบอื่น\n"
            + "ทุกคิวต้องมีเลขลำดับบนบรรทัดของตัวเอง ตามด้วยเวลา HH:MM:SS,mmm --> HH:MM:SS,mmm และข้อความภาษาไทย แล้วเว้นบรรทัดก่อนคิวถัดไป\n"
            + "เวลาเริ่มจาก 00:00:00,000 ของคลิปเสียงที่แนบ ห้าม Markdown ห้ามคำอธิบาย ห้ามข้อความนอก SRT หากไม่มีคำพูดจริงให้ส่งผลลัพธ์ว่าง";

        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", prompt));
        parts.put(new JSONObject().put("inlineData", new JSONObject()
            .put("mimeType", audioMimeType(audioFile))
            .put("data", b64)));

        JSONObject body = new JSONObject();
        body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
        body.put("generationConfig", new JSONObject().put("temperature", 0.1).put("maxOutputTokens", 8192));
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
        if (cands == null || cands.length() == 0) throw new IllegalStateException("Gemini ไม่มี candidate: " + obj.optString("promptFeedback", "ไม่ระบุเหตุผล"));
        JSONObject candidate = cands.optJSONObject(0);
        JSONObject cont = candidate != null ? candidate.optJSONObject("content") : null;
        JSONArray pArr = cont != null ? cont.optJSONArray("parts") : null;
        StringBuilder responseText = new StringBuilder();
        if (pArr != null) for (int i = 0; i < pArr.length(); i++) {
            JSONObject part = pArr.optJSONObject(i);
            if (part != null) { String piece = part.optString("text", ""); if (!piece.isEmpty()) { if (responseText.length() > 0) responseText.append("\n"); responseText.append(piece); } }
        }
        String srtText = responseText.toString().replace("\r", "").trim();
        if (srtText.isEmpty()) throw new IllegalStateException("Gemini ไม่มีข้อความ (finishReason=" + (candidate == null ? "ไม่มี content" : candidate.optString("finishReason", "ไม่ระบุเหตุผล")) + ", model=" + model + ")");
        List<SubtitleCue> parsed = parseGeminiSrt(srtText);
        for (SubtitleCue c : parsed) {
            c.startMs += offsetMs;
            c.endMs += offsetMs;
            c.translatedText = c.originalText;
        }
        return parsed;
    }

    // Remove legacy SRT-editor instructions that conflict with audio-to-SRT generation.
    static String sanitizeGeminiStyle(String customPrompt) {
        StringBuilder safe = new StringBuilder();
        safe.append("แนวทางการแปลบทสนทนาสำหรับเรื่องที่มีธีมผู้ใหญ่: คงน้ำเสียง ความสัมพันธ์ อารมณ์ขัน คำหยาบ และนัยทางสังคมตามต้นฉบับอย่างเหมาะสม ใช้ภาษาไทยเป็นธรรมชาติ ไม่ทำให้บทสนทนาดูเด็กลงหรือหยาบเกินต้นฉบับ ห้ามแต่งเติมเหตุการณ์หรือรายละเอียดทางเพศที่ไม่มีในต้นฉบับ และให้เลี่ยงการบรรยายเรื่องเพศอย่างโจ่งแจ้ง\\n");
        if (customPrompt == null || customPrompt.trim().isEmpty()) return safe.toString();
        for (String line : customPrompt.replace("\\r", "").split("\\n")) {
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.contains("หมายเลขบรรทัด") || lower.contains("บรรทัด [") ||
                lower.contains("ห้ามรวมบรรทัด") || lower.contains("1:1") ||
                lower.contains("preserve line numbers") || lower.contains("line number")) continue;
            if (safe.length() > 0) safe.append("\\n");
            safe.append(line.trim());
        }
        return safe.toString();
    }

    private static String audioMimeType(File file) {
        String name = file == null ? "" : file.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".mp3")) return "audio/mpeg";
        if (name.endsWith(".wav")) return "audio/wav";
        if (name.endsWith(".m4a") || name.endsWith(".mp4")) return "audio/mp4";
        if (name.endsWith(".aac")) return "audio/aac";
        if (name.endsWith(".ogg") || name.endsWith(".opus")) return "audio/ogg";
        return "audio/mp4";
    }

    private static List<SubtitleCue> parseGeminiSrt(String raw) {
        List<SubtitleCue> out = new ArrayList<>();
        if (raw == null) return out;
        String text = raw.replace("\r", "").trim();
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
            "(?m)^\\s*(?:\\d+\\s*)?(\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}|\\d{1,2}:\\d{2}[,.]\\d{1,3})\\s*-->\\s*(\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}|\\d{1,2}:\\d{2}[,.]\\d{1,3})(?:\\s+.*)?$");
        java.util.regex.Matcher m = pattern.matcher(text);
        List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
        List<Long> from = new ArrayList<>(), to = new ArrayList<>();
        while (m.find()) { starts.add(m.start()); ends.add(m.end()); from.add(parseFlexibleTime(m.group(1))); to.add(parseFlexibleTime(m.group(2))); }
        for (int i = 0; i < starts.size(); i++) {
            int bodyEnd = i + 1 < starts.size() ? starts.get(i + 1) : text.length();
            String body = text.substring(ends.get(i), bodyEnd).replaceAll("(?m)^\\s*\\d+\\s*$", "").trim();
            long st = from.get(i), en = to.get(i);
            if (!body.isEmpty() && st >= 0 && en > st) out.add(new SubtitleCue(out.size() + 1, st, en, body, ""));
        }
        return out;
    }

    private static long parseFlexibleTime(String value) {
        try {
            String[] main = value.replace(',', '.').split(":");
            long h = 0, min;
            String secPart;
            if (main.length == 3) { h = Long.parseLong(main[0]); min = Long.parseLong(main[1]); secPart = main[2]; }
            else if (main.length == 2) { min = Long.parseLong(main[0]); secPart = main[1]; }
            else return -1;
            String[] sec = secPart.split("\\.");
            long millis = sec.length > 1 ? Long.parseLong((sec[1] + "00").substring(0, 3)) : 0;
            return h * 3600000L + min * 60000L + Long.parseLong(sec[0]) * 1000L + millis;
        } catch (Exception ignored) { return -1; }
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
