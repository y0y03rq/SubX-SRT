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
        default void onQuality(int checked, int repaired, int remainingIssues) {}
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
        return translateAll(store, cues, sceneContext, cancelled, new AtomicBoolean(false), listener);
    }

    public static String translateAll(
            V2Store store,
            List<SubtitleCue> cues,
            String sceneContext,
            AtomicBoolean cancelled,
            AtomicBoolean paused,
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
                    try {
                        awaitIfPaused(cancelled, paused);
                        if (cancelled.get()) return;
                        boolean batchAlreadyTranslated = true;
                        for (int i = start; i < end; i++) {
                            String source = cues.get(i).originalText == null ? "" : cues.get(i).originalText.trim();
                            String translated = cues.get(i).translatedText == null ? "" : cues.get(i).translatedText.trim();
                            if (!source.isEmpty() && translated.isEmpty()) { batchAlreadyTranslated = false; break; }
                        }
                        if (batchAlreadyTranslated) {
                            int done = doneCount.addAndGet(end - start);
                            if (listener != null) listener.onBatch(Math.min(done, total), total, usedProvider.get() + " [Checkpoint]");
                            return;
                        }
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
                            usedProvider.set(fallback.name + " (Fallback) [" + fallback.model + "]");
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
            // Never continue to QA/export when a translation batch failed: that could
            // silently produce a partially translated subtitle file.
            if (firstError.get() != null && !cancelled.get()) {
                throw firstError.get();
            }
        } finally {
            pool.shutdownNow();
        }

        // Pass 2: ตรวจทุกบรรทัดเทียบต้นฉบับ ไม่จำกัดแค่บรรทัดว่างหรือมีอักษรต่างภาษา
        // แบ่งชุดเล็กเพื่อรักษาการจับคู่หมายเลข และซ่อมเฉพาะเมื่อโมเดลตรวจพบความผิดพลาด
        if (!cancelled.get()) {
            V2Store.AiProfile configuredQa = store.findProfile(store.qaProfileId);
            V2Store.AiProfile repairProf = (configuredQa != null && configuredQa.apiKey != null && !configuredQa.apiKey.trim().isEmpty())
                ? configuredQa : ((fallback != null && fallback.apiKey != null && !fallback.apiKey.trim().isEmpty()) ? fallback : primary);
            if (repairProf != null && repairProf.apiKey != null && !repairProf.apiKey.trim().isEmpty()) {
                usedProvider.set(usedProvider.get() + " · QA/Repair: " + repairProf.name + " [" + repairProf.model + "]");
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
                int totalRepaired = 0;
                int totalRemainingIssues = 0;
                for (int b = 0; b < total && !cancelled.get(); b += reviewBatchSize) {
                    awaitIfPaused(cancelled, paused);
                    int bEnd = Math.min(total, b + reviewBatchSize);
                    StringBuilder msg = new StringBuilder();
                    if (b > 0) {
                        SubtitleCue prev = cues.get(b - 1);
                        msg.append("[บริบทก่อนหน้า] ").append(safeLine(prev.originalText)).append("\n");
                    }
                    for (int i = b; i < bEnd; i++) {
                        SubtitleCue c = cues.get(i);
                        msg.append("[").append(i + 1).append("] ต้นฉบับ: ").append(safeLine(c.originalText))
                           .append("\nคำแปลปัจจุบัน: ").append(safeLine(c.translatedText).isEmpty() ? "[ว่าง]" : safeLine(c.translatedText)).append("\n");
                    }
                    if (bEnd < total) {
                        SubtitleCue next = cues.get(bEnd);
                        msg.append("[บริบทถัดไป] ").append(safeLine(next.originalText)).append("\n");
                    }
                    if (listener != null) listener.onBatch(Math.min(bEnd, total), total,
                        "QA/Repair " + repairProf.name + " [" + repairProf.model + "] · " + bEnd + "/" + total);
                    Map<Integer, String> checked = requestCompleteBatch(repairProf, reviewSys, msg.toString(), b + 1, bEnd);
                    if (checked == null) {
                        // Do not mark the batch as passed when the reviewer returned malformed output.
                        throw new IllegalStateException("ผลตรวจคำแปลไม่ครบชุด บรรทัด " + (b + 1) + "-" + bEnd + " กรุณาลองใหม่");
                    }

                    Map<Integer, String> beforeRepair = new HashMap<>();
                    Map<Integer, String> repaired = new HashMap<>();
                    for (int i = b; i < bEnd; i++) {
                        String originalTranslation = safeLine(cues.get(i).translatedText);
                        String candidate = checked.get(i + 1).trim();
                        if (candidate.equalsIgnoreCase("[SKIP]")) {
                            if (!safeLine(cues.get(i).originalText).isEmpty()
                                    && !ELLIPSIS_ONLY.matcher(safeLine(cues.get(i).originalText)).matches()) {
                                // A spoken source line must not be silently discarded by QA.
                                candidate = originalTranslation;
                            } else {
                                candidate = "[SKIP]";
                            }
                        } else {
                            candidate = ThaiNaturalizerBridge.polish(candidate);
                        }
                        beforeRepair.put(i + 1, originalTranslation);
                        repaired.put(i + 1, candidate);
                        cues.get(i).translatedText = candidate;
                    }

                    // Verify only changed lines against their source again. If verification output
                    // is incomplete, revert those lines to the pre-review text instead of accepting
                    // an unverified repair.
                    StringBuilder verifyMsg = new StringBuilder();
                    int changed = 0;
                    for (int i = b; i < bEnd; i++) {
                        String oldText = beforeRepair.get(i + 1);
                        String candidate = repaired.get(i + 1);
                        if (!candidate.equals(oldText)) {
                            SubtitleCue c = cues.get(i);
                            verifyMsg.append("[").append(i + 1).append("] ต้นฉบับ: ").append(safeLine(c.originalText))
                                .append("\nคำแปลหลังซ่อม: ").append(candidate).append("\n");
                            changed++;
                        }
                    }
                    if (changed > 0 && !cancelled.get()) {
                        String verifySys =
                            "คุณคือผู้ตรวจสอบคำแปลภาษาไทยรอบสุดท้าย ตรวจว่าคำแปลหลังซ่อมตรงกับต้นฉบับครบถ้วนหรือไม่ " +
                            "แก้เฉพาะเมื่อยังมีความหมายผิด คำสำคัญตกหล่น หรือภาษาไทยไม่เป็นธรรมชาติ ห้ามแต่งหรือเพิ่มข้อมูล " +
                            "ตอบทุกหมายเลขที่ได้รับให้ครบในรูปแบบ [หมายเลข] คำแปลภาษาไทย หนึ่งบรรทัดต่อหมายเลข ห้ามคำอธิบาย";
                        Map<Integer, String> verified = requestCompleteBatch(repairProf, verifySys, verifyMsg.toString(), 1, -1);
                        if (verified == null) {
                            for (int i = b; i < bEnd; i++) {
                                if (!repaired.get(i + 1).equals(beforeRepair.get(i + 1))) {
                                    cues.get(i).translatedText = beforeRepair.get(i + 1);
                                }
                            }
                        } else {
                            for (int i = b; i < bEnd; i++) {
                                String oldText = beforeRepair.get(i + 1);
                                String candidate = repaired.get(i + 1);
                                if (!candidate.equals(oldText)) {
                                    String finalText = verified.get(i + 1);
                                    if (finalText == null || finalText.trim().isEmpty()) {
                                        cues.get(i).translatedText = oldText;
                                    } else {
                                        String clean = finalText.trim();
                                        cues.get(i).translatedText = clean.equalsIgnoreCase("[SKIP]")
                                            ? oldText : ThaiNaturalizerBridge.polish(clean);
                                    }
                                }
                            }
                        }
                    }
                    for (int i = b; i < bEnd; i++) {
                        SubtitleCue cue = cues.get(i);
                        String before = beforeRepair.get(i + 1);
                        String after = safeLine(cue.translatedText);
                        if (!after.equals(before)) totalRepaired++;
                        String source = safeLine(cue.originalText);
                        if ((!source.isEmpty() && (after.isEmpty() || after.equalsIgnoreCase("[SKIP]")))
                                || !cue.hasValidTiming()) totalRemainingIssues++;
                    }
                    if (listener != null) {
                        listener.onQuality(bEnd, totalRepaired, totalRemainingIssues);
                        listener.onBatch(Math.min(bEnd, total), total,
                            "ตรวจซ้ำคำแปล " + bEnd + "/" + total);
                    }
                }
            }
        }
        // ไม่ลบอักษรต่างภาษาแบบทิ้งดื้อ ๆ เพราะอาจทำให้ชื่อเฉพาะหรือความหมายหาย
        // การแก้คำแปลต้องอาศัยการเทียบต้นฉบับใน Pass 2 เท่านั้น
        return usedProvider.get();
    }

    private static void awaitIfPaused(AtomicBoolean cancelled, AtomicBoolean paused) throws InterruptedException {
        while (paused != null && paused.get() && !cancelled.get()) {
            try { Thread.sleep(250L); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cancelled.set(true);
                throw e;
            }
        }
    }

    private static String safeLine(String value) {
        return value == null ? "" : value.replace("\r", " ").replace("\n", " ").trim();
    }

    private static Map<Integer, String> requestCompleteBatch(V2Store.AiProfile profile, String system,
            String user, int firstId, int lastId) throws Exception {
        Exception lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String prompt = attempt == 0 ? system : system +
                    "\nสำคัญ: คำตอบก่อนหน้าไม่ครบหรือรูปแบบไม่ถูกต้อง กรุณาส่งหมายเลขที่ร้องขอให้ครบทุกหมายเลข โดยหนึ่งหมายเลขต่อหนึ่งบรรทัด";
                Map<Integer, String> parsed = parseNumberedLines(callProfileWithKeyRotation(profile, prompt, user));
                boolean complete = true;
                if (lastId >= firstId) {
                    for (int id = firstId; id <= lastId; id++) {
                        if (!parsed.containsKey(id) || parsed.get(id) == null || parsed.get(id).trim().isEmpty()) {
                            complete = false; break;
                        }
                    }
                } else {
                    // Verification requests contain only changed global cue IDs; require each
                    // requested ID by extracting them from the input itself.
                    Matcher ids = Pattern.compile("(?m)^\\[(\\d+)\\]").matcher(user);
                    int count = 0;
                    while (ids.find()) {
                        int id = Integer.parseInt(ids.group(1));
                        count++;
                        if (!parsed.containsKey(id) || parsed.get(id) == null || parsed.get(id).trim().isEmpty()) {
                            complete = false; break;
                        }
                    }
                    if (count == 0) complete = false;
                }
                if (complete) return parsed;
                lastError = new IllegalStateException("AI returned an incomplete numbered response");
            } catch (Exception e) {
                lastError = e;
            }
        }
        return null;
    }

    private static String buildSystemPrompt(V2Store store, String sceneContext) {
        StringBuilder sb = new StringBuilder();
        sb.append(store.customPrompt == null || store.customPrompt.trim().isEmpty() ? V2Store.DEFAULT_PROMPT : store.customPrompt.trim());
        if (store.systemMemory != null && !store.systemMemory.trim().isEmpty()) {
            sb.append("\n\n[System Memory / ข้อมูลประจำเรื่อง]\n").append(store.systemMemory.trim());
        }
        if (store.glossaryText != null && !store.glossaryText.trim().isEmpty()) {
            sb.append("\n\n[Glossary / คลังคำศัพท์บังคับ]\n")
              .append("ใช้คำแปลตามรายการนี้อย่างสม่ำเสมอ หากบริบทไม่ขัดกับความหมายต้นฉบับ และห้ามแสดงคำอธิบายเพิ่ม:\n")
              .append(store.glossaryText.trim());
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
                try { int id = Integer.parseInt(m.group(1)); String value = m.group(2).trim(); map.put(id, map.containsKey(id) ? "" : value); } catch (Exception ignored) {}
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
