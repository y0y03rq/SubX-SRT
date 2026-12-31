package com.subx.studio.v2;

import com.subx.studio.model.SubtitleCue;
import com.subx.studio.translate.ThaiNaturalizerBridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class V2AiTranslator {

    private static final Pattern HAS_JP_CHAR = Pattern.compile("[\u3000-\u303F\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF\uFF66-\uFF9F]");
    private static final Pattern ELLIPSIS_ONLY = Pattern.compile("^[\\.。…\\s\\-~—]+$");

    public interface ProgressListener {
        void onBatch(int done, int total, String providerName);
    }

    public static String testProfile(V2Store.AiProfile profile) throws Exception {
        if (profile == null || profile.apiKey == null || profile.apiKey.trim().isEmpty()) {
            throw new IllegalStateException("กรุณาใส่ API Key ก่อนทดสอบ");
        }
        String firstKey = profile.apiKey.split(",")[0].trim();
        String resp = callModel(profile, firstKey, "You are a helpful assistant.", "Reply with only: OK");
        if (resp == null || resp.trim().isEmpty()) throw new IllegalStateException("ไม่ได้รับข้อความตอบกลับ");
        return resp.trim();
    }

    public static String translateAll(
            V2Store store,
            List<SubtitleCue> cues,
            String sceneContext,
            AtomicBoolean cancelled,
            ProgressListener listener
    ) throws Exception {
        final V2Store.AiProfile primary = store.findProfile(store.primaryProfileId);
        V2Store.AiProfile rawFallback = store.findProfile(store.fallbackProfileId);
        final V2Store.AiProfile fallback = (rawFallback != null && primary != null && rawFallback.id.equals(primary.id)) ? null : rawFallback;

        String sysPrompt = buildSystemPrompt(store, sceneContext);
        int batchSize = 40;
        int total = cues.size();
        AtomicReference<String> usedProvider = new AtomicReference<>(primary != null ? primary.name : "AI");
        AtomicInteger doneCount = new AtomicInteger(0);

        List<int[]> ranges = new ArrayList<>();
        for (int start = 0; start < total; start += batchSize) {
            ranges.add(new int[]{ start, Math.min(total, start + batchSize) });
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<?>> futures = new ArrayList<>();
        AtomicReference<Exception> firstError = new AtomicReference<>(null);

        try {
            for (int[] r : ranges) {
                final int start = r[0], end = r[1];
                futures.add(pool.submit(() -> {
                    if (cancelled.get()) return;
                    try {
                        StringBuilder userMsg = new StringBuilder();
                        // Include one neighboring cue on each side as context, but only translate
                        // the numbered cues inside this batch. This keeps speaker references coherent
                        // without changing cue order or allowing context lines to be re-numbered.
                        if (start > 0) {
                            userMsg.append("[CONTEXT PREVIOUS] ")
                                   .append(cues.get(start - 1).originalText == null ? "" : cues.get(start - 1).originalText.replace("\n", " ").trim())
                                   .append("\n");
                        }
                        for (int i = start; i < end; i++) {
                            userMsg.append("[").append(i + 1).append("] ")
                                   .append(cues.get(i).originalText == null ? "" : cues.get(i).originalText.replace("\n", " ").trim()).append("\n");
                        }
                        if (end < total) {
                            userMsg.append("[CONTEXT NEXT] ")
                                   .append(cues.get(end).originalText == null ? "" : cues.get(end).originalText.replace("\n", " ").trim())
                                   .append("\n");
                        }
                        String reply = null;
                        Exception err1 = null;
                        if (primary != null && primary.apiKey != null && !primary.apiKey.trim().isEmpty()) {
                            try {
                                reply = callProfileWithKeyRotation(primary, sysPrompt, userMsg.toString());
                                usedProvider.set(primary.name + " [" + primary.model + "]");
                            } catch (Exception e) { err1 = e; }
                        }
                        if (reply == null && fallback != null && fallback.apiKey != null && !fallback.apiKey.trim().isEmpty()) {
                            reply = callProfileWithKeyRotation(fallback, sysPrompt, userMsg.toString());
                            usedProvider.set(fallback.name + " (Fallback)");
                        }
                        if (reply == null) {
                            throw (err1 != null ? err1 : new IllegalStateException("กรุณาใส่ API Key ในหน้าตั้งค่าก่อนแปลภาษา"));
                        }
                        Map<Integer, String> parsed = parseNumberedLines(reply);
                        for (int i = start; i < end; i++) {
                            String tr = parsed.get(i + 1);
                            if (tr != null && !tr.trim().isEmpty()) {
                                cues.get(i).translatedText = ThaiNaturalizerBridge.polish(tr.trim());
                            }
                        }
                        int done = doneCount.addAndGet(end - start);
                        if (listener != null) listener.onBatch(Math.min(done, total), total, usedProvider.get());
                    } catch (Exception e) {
                        firstError.compareAndSet(null, e);
                    }
                }));
            }
            for (Future<?> f : futures) {
                try { f.get(); } catch (Exception ignored) {}
            }
            // ปล่อยให้ Pass 2 ซ่อม Batch ที่ Error อัตโนมัติ
        } finally {
            pool.shutdownNow();
        }

        // Pass 2: ตรวจทุกบรรทัดเทียบต้นฉบับ ไม่จำกัดแค่บรรทัดว่างหรือมีอักษรต่างภาษา
        // แบ่งชุดเล็กเพื่อรักษาการจับคู่หมายเลข และซ่อมเฉพาะเมื่อโมเดลตรวจพบความผิดพลาด
        if (!cancelled.get()) {
            V2Store.AiProfile repairProf = (fallback != null && fallback.apiKey != null && !fallback.apiKey.trim().isEmpty()) ? fallback : primary;
            if (repairProf != null && repairProf.apiKey != null && !repairProf.apiKey.trim().isEmpty()) {
                final int reviewBatchSize = 20;
                final String reviewSys =
                    "คุณคือผู้ตรวจแก้คำแปลซับไตเติลภาษาไทยระดับมืออาชีพ ตรวจเทียบข้อความต้นฉบับและคำแปลที่ให้มาแบบบรรทัดต่อบรรทัด " +
                    "เป้าหมายคือภาษาไทยที่เป็นธรรมชาติ อ่านลื่น ตรงความหมายและบริบท ไม่ใช่แปลตามคำจนแข็งทื่อ.\n" +
                    "ตรวจทุกบรรทัด: ความหมายผิด, ใจความหรือคำสำคัญตกหล่น, แปลเกินต้นฉบับ, ประธาน/ผู้พูด/สรรพนามผิด, " +
                    "ระดับภาษาและน้ำเสียงไม่ตรง, ประโยคไทยไม่เป็นธรรมชาติ, มีข้อความต้นฉบับหลงเหลือโดยไม่จำเป็น, หรือคำแปลว่าง/เสีย.\n" +
                    "ให้แก้เฉพาะบรรทัดที่จำเป็น แต่ต้องส่งคืนครบทุกหมายเลข. รักษาชื่อเฉพาะและคำทับศัพท์ที่เหมาะสม. " +
                    "ใช้บริบทจากบรรทัดข้างเคียงอย่างระมัดระวัง ห้ามแต่งข้อมูลหรือเพิ่มความหมายที่ต้นฉบับไม่มี.\n" +
                    "รูปแบบคำตอบบังคับ: [หมายเลข] คำแปลภาษาไทย หนึ่งบรรทัดต่อหนึ่งหมายเลขเท่านั้น " +
                    "ห้ามคำอธิบาย ห้าม Markdown ห้ามรวม/ข้าม/สลับหมายเลข. ถ้าต้นฉบับไม่มีคำพูดที่ควรแสดงจริง ๆ ให้ใช้ [SKIP].";
                for (int b = 0; b < total && !cancelled.get(); b += reviewBatchSize) {
                    int bEnd = Math.min(total, b + reviewBatchSize);
                    StringBuilder msg = new StringBuilder();
                    for (int i = b; i < bEnd; i++) {
                        SubtitleCue c = cues.get(i);
                        String orig = c.originalText == null ? "" : c.originalText.replace("\n", " ").trim();
                        String tr = c.translatedText == null ? "" : c.translatedText.replace("\n", " ").trim();
                        msg.append("[").append(i + 1).append("] ต้นฉบับ: ").append(orig)
                           .append("\nคำแปลปัจจุบัน: ").append(tr.isEmpty() ? "[ว่าง]" : tr).append("\n");
                    }
                    if (listener != null) listener.onBatch(Math.min(bEnd, total), total,
                        "ตรวจเทียบต้นฉบับและซ่อมคำแปล " + bEnd + "/" + total);
                    String reviewed = callProfileWithKeyRotation(repairProf, reviewSys, msg.toString());
                    Map<Integer, String> checked = parseNumberedLines(reviewed);
                    // Fail closed on malformed/incomplete model output. Never partially shift
                    // or overwrite a batch when one cue ID is missing or duplicated/garbled.
                    boolean completeBatch = true;
                    for (int i = b; i < bEnd; i++) {
                        if (!checked.containsKey(i + 1) || checked.get(i + 1) == null
                                || checked.get(i + 1).trim().isEmpty()) {
                            completeBatch = false;
                            break;
                        }
                    }
                    if (!completeBatch) {
                        continue;
                    }
                    for (int i = b; i < bEnd; i++) {
                        String clean = checked.get(i + 1).trim();
                        cues.get(i).translatedText = clean.equalsIgnoreCase("[SKIP]")
                            ? "[SKIP]" : ThaiNaturalizerBridge.polish(clean);
                    }
                }
            }
        }
        // ไม่ลบอักษรต่างภาษาแบบทิ้งดื้อ ๆ เพราะอาจทำให้ชื่อเฉพาะหรือความหมายหาย
        // การแก้คำแปลต้องอาศัยการเทียบต้นฉบับใน Pass 2 เท่านั้น
        return usedProvider.get();
    }

    private static String buildSystemPrompt(V2Store store, String sceneContext) {
        StringBuilder sb = new StringBuilder();
        sb.append(store.customPrompt == null || store.customPrompt.trim().isEmpty() ? V2Store.DEFAULT_PROMPT : store.customPrompt.trim());
        if (store.systemMemory != null && !store.systemMemory.trim().isEmpty()) {
            sb.append("\n\n[System Memory / ข้อมูลประจำเรื่อง]\n").append(store.systemMemory.trim());
        }
        if (sceneContext != null && !sceneContext.trim().isEmpty()) {
            sb.append("\n\n[บริบทฉากเพิ่มเติมสำหรับงานนี้]\n").append(sceneContext.trim());
        }
        return sb.toString();
    }

    private static String callProfileWithKeyRotation(V2Store.AiProfile p, String sys, String user) throws Exception {
        String[] keys = p.apiKey.split(",");
        Exception lastErr = null;
        long[] waits = { 3500L, 7500L, 14000L };
        for (int attempt = 0; attempt < waits.length; attempt++) {
            for (String k : keys) {
                String key = k.trim();
                if (key.isEmpty()) continue;
                try {
                    return callModel(p, key, sys, user);
                } catch (Exception e) {
                    lastErr = e;
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("429") || msg.contains("rate_limit")) {
                        try { Thread.sleep(waits[attempt]); } catch (InterruptedException ignored) {}
                    }
                }
            }
        }
        throw (lastErr != null ? lastErr : new IllegalStateException("ไม่มีคีย์ที่ใช้งานได้สำหรับ " + p.name));
    }

    private static String callModel(V2Store.AiProfile p, String apiKey, String sys, String user) throws Exception {
        if ("gemini".equalsIgnoreCase(p.type)) return callGemini(p.model, apiKey, sys, user);
        String base = (p.baseUrl == null ? "" : p.baseUrl.trim());
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String endpoint = base.endsWith("/chat/completions") ? base : (base + "/chat/completions");

        JSONObject body = new JSONObject();
        body.put("model", p.model == null ? "" : p.model.trim());
        if (String.valueOf(p.model == null ? "" : p.model.trim()).toLowerCase().contains("qwen3")) { body.put("reasoning_effort", "none"); }
        body.put("temperature", 0.3);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sys));
        msgs.put(new JSONObject().put("role", "user").put("content", user));
        body.put("messages", msgs);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(90_000);
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String resp = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        if (code < 200 || code >= 300) throw new IllegalStateException(p.name + " HTTP " + code + ": " + resp);
        JSONObject obj = new JSONObject(resp);
        return obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }

    private static String callGemini(String model, String apiKey, String sys, String user) throws Exception {
        String m = (model == null || model.trim().isEmpty()) ? "gemini-3.5-flash-lite" : model.trim();
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + apiKey;
        JSONObject body = new JSONObject();
        body.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sys))));
        body.put("contents", new JSONArray().put(new JSONObject().put("role", "user")
            .put("parts", new JSONArray().put(new JSONObject().put("text", user)))));
        body.put("generationConfig", new JSONObject().put("temperature", 0.35));
        JSONArray sf = new JSONArray();
        for (String cat : new String[]{"HARM_CATEGORY_HARASSMENT","HARM_CATEGORY_HATE_SPEECH","HARM_CATEGORY_SEXUALLY_EXPLICIT","HARM_CATEGORY_DANGEROUS_CONTENT"}) sf.put(new JSONObject().put("category", cat).put("threshold", "BLOCK_NONE"));
        body.put("safetySettings", sf);

        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(90_000);
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String resp = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        if (code < 200 || code >= 300) throw new IllegalStateException("Gemini HTTP " + code + ": " + resp);
        JSONObject obj = new JSONObject(resp);
        JSONArray cands = obj.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) throw new IllegalStateException("GEMINI_BLOCKED");
        JSONObject cont = cands.getJSONObject(0).optJSONObject("content");
        JSONArray pArr = cont != null ? cont.optJSONArray("parts") : null;
        if (pArr == null || pArr.length() == 0) throw new IllegalStateException("GEMINI_BLOCKED");
        return pArr.getJSONObject(0).optString("text", "");
    }

    private static Map<Integer, String> parseNumberedLines(String text) {
        Map<Integer, String> map = new HashMap<>();
        Pattern pat = Pattern.compile("^\\s*\\[?(\\d+)\\]?[\\.:\\)\\-]?\\s*(.+)$");
        for (String line : text.split("\n")) {
            Matcher m = pat.matcher(line);
            if (m.find()) {
                try { map.put(Integer.parseInt(m.group(1)), m.group(2).trim()); } catch (Exception ignored) {}
            }
        }
        return map;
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
