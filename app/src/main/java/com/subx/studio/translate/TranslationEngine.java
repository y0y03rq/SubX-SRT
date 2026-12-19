package com.subx.studio.translate;

import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Batch subtitle translation through any OpenAI-compatible /chat/completions endpoint.
 *
 * Changes vs. the first version:
 *  - network timeouts (before: none -> one stalled socket froze the whole queue forever)
 *  - retry with exponential back-off on 429 / 5xx / IO errors (honours Retry-After)
 *  - each batch uses LOCAL ids 1..n (before: cueId, which is 0 or duplicated after edits/imports,
 *    so translations could land on the wrong cue)
 *  - strips <think> blocks / code fences, falls back to "[n] text" lines when the model ignores JSON
 *  - one re-ask for the lines the model skipped
 *  - cancellation + progress callbacks
 */
public class TranslationEngine {
    public interface Progress { void onProgress(int doneCues, int totalCues); }

    public static class Config {
        public String baseUrl, apiKey, model;
        public String sourceLang = "auto", targetLang = "Thai";
        public String systemPrompt = "";
        public int batchSize = 15;
        public AtomicBoolean cancelled;   // optional
        public Progress progress;         // optional
    }

    public static class TranslationResult {
        public int translatedCount;
        public int missingCount;
        public boolean isPartialWarning() { return missingCount > 0; }
    }

    private static final Pattern THINK_RE = Pattern.compile("<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINE_RE = Pattern.compile("^\\s*\\[?(\\d+)\\]?[\\.:)\\-]?\\s+(.+)$");
    private static final int MAX_ATTEMPTS = 4;

    public TranslationResult translateCues(List<SubtitleCue> cues, Config cfg) throws Exception {
        TranslationResult res = new TranslationResult();
        int total = cues.size();
        int batchSize = Math.max(5, Math.min(30, cfg.batchSize));
        boolean[] useEffort = { cfg.model != null && cfg.model.startsWith("openai/gpt-oss") };

        for (int i = 0; i < total; i += batchSize) {
            if (cfg.cancelled != null && cfg.cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            List<SubtitleCue> batch = new ArrayList<>(cues.subList(i, Math.min(i + batchSize, total)));

            // cues without source text have nothing to translate
            List<SubtitleCue> todo = new ArrayList<>();
            for (SubtitleCue c : batch) if (c.originalText != null && !c.originalText.trim().isEmpty()) todo.add(c);

            Map<Integer, String> mapped = todo.isEmpty() ? new HashMap<>() : callLlmBatch(todo, cfg, useEffort);

            // re-ask once for whatever the model skipped
            List<SubtitleCue> missing = new ArrayList<>();
            for (int k = 0; k < todo.size(); k++) {
                String tr = mapped.get(k + 1);
                if (tr == null || tr.trim().isEmpty()) missing.add(todo.get(k));
            }
            Map<Integer, String> second = missing.isEmpty() ? new HashMap<>() : callLlmBatch(missing, cfg, useEffort);

            for (int k = 0; k < todo.size(); k++) {
                SubtitleCue cue = todo.get(k);
                String tr = mapped.get(k + 1);
                if (tr == null || tr.trim().isEmpty()) {
                    int mi = missing.indexOf(cue);
                    tr = mi >= 0 ? second.get(mi + 1) : null;
                }
                if (tr != null && !tr.trim().isEmpty()) {
                    cue.translatedText = tr.trim();
                    res.translatedCount++;
                } else {
                    res.missingCount++;
                }
            }
            if (cfg.progress != null) cfg.progress.onProgress(Math.min(total, i + batch.size()), total);
        }
        return res;
    }

    private Map<Integer, String> callLlmBatch(List<SubtitleCue> batch, Config cfg, boolean[] useEffort) throws Exception {
        JSONArray inputArr = new JSONArray();
        for (int k = 0; k < batch.size(); k++) {
            JSONObject o = new JSONObject();
            o.put("id", k + 1);                                   // local id, not cueId
            o.put("text", batch.get(k).originalText.replace("\n", " ").trim());
            inputArr.put(o);
        }
        String sys = "Translate subtitles from " + cfg.sourceLang + " to " + cfg.targetLang
                + ". Return ONLY a JSON array of objects [{\"id\": <id>, \"text\": \"<translated>\"}] with exactly one"
                + " object per input id, same ids, no merging or skipping, no notes, no markdown.\n"
                + (cfg.systemPrompt != null ? cfg.systemPrompt : "");

        Exception last = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            if (cfg.cancelled != null && cfg.cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            HttpURLConnection conn = null;
            try {
                JSONObject payload = new JSONObject();
                payload.put("model", cfg.model);
                payload.put("temperature", 0.2);
                if (useEffort[0]) payload.put("reasoning_effort", "low");   // gpt-oss: reasoning tokens otherwise eat the output budget
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "system").put("content", sys));
                msgs.put(new JSONObject().put("role", "user").put("content", inputArr.toString()));
                payload.put("messages", msgs);

                conn = (HttpURLConnection) new URL(cfg.baseUrl).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(90_000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String body = readAll(is);

                if (code >= 200 && code < 300) {
                    JSONObject root = new JSONObject(body);
                    String content = root.getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").optString("content", "");
                    return parseReply(content, batch.size());
                }

                String msg = "HTTP " + code + ": " + (body.length() > 200 ? body.substring(0, 200) + "..." : body);
                if (code == 400 && useEffort[0]) {          // endpoint rejected reasoning_effort -> retry without it
                    useEffort[0] = false;
                    last = new IllegalStateException(msg);
                    continue;
                }
                if (code == 404) throw new IllegalStateException(msg + "  (ชื่อโมเดล/URL ไม่ถูกต้อง หรือโมเดลถูกยกเลิกแล้ว — ตรวจใน Settings)");
                if (code == 401 || code == 403) throw new IllegalStateException(msg + "  (API Key ไม่ถูกต้องหรือไม่มีสิทธิ์)");
                if (code != 429 && code < 500) throw new IllegalStateException(msg);

                last = new IllegalStateException(msg);
                long wait = retryAfterMs(conn, attempt);
                sleep(wait, cfg);
            } catch (InterruptedException ie) {
                throw ie;
            } catch (IllegalStateException fatal) {
                throw fatal;
            } catch (IOException io) {
                last = io;
                sleep(1500L << attempt, cfg);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last != null ? last : new IllegalStateException("แปลไม่สำเร็จ");
    }

    /** id (1..n) -> translated text. */
    static Map<Integer, String> parseReply(String content, int expected) {
        Map<Integer, String> out = new HashMap<>();
        if (content == null) return out;
        String c = THINK_RE.matcher(content).replaceAll("");
        int endThink = c.toLowerCase(Locale.ROOT).lastIndexOf("</think>");
        if (endThink >= 0) c = c.substring(endThink + 8);
        c = c.trim();

        int s = c.indexOf('['), e = c.lastIndexOf(']');
        if (s >= 0 && e > s) {
            try {
                JSONArray arr = new JSONArray(c.substring(s, e + 1));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    int id = -1;
                    Object rawId = item.opt("id");                  // number or numeric string ("2")
                    if (rawId instanceof Number) id = ((Number) rawId).intValue();
                    else if (rawId != null) { try { id = Integer.parseInt(rawId.toString().trim()); } catch (NumberFormatException ignored) { } }
                    String text = item.optString("text", "");
                    if (id >= 1 && id <= expected && !text.trim().isEmpty()) out.put(id, text);
                }
            } catch (Exception ignored) { /* fall through to line parser */ }
        }
        if (out.size() < expected) {                       // model answered in "[1] text" lines instead of JSON
            for (String line : c.split("\\r?\\n")) {
                Matcher m = LINE_RE.matcher(line);
                if (m.find()) {
                    int id = Integer.parseInt(m.group(1));
                    if (id >= 1 && id <= expected && !out.containsKey(id)) out.put(id, m.group(2).trim());
                }
            }
        }
        return out;
    }

    private static long retryAfterMs(HttpURLConnection conn, int attempt) {
        try {
            String ra = conn.getHeaderField("Retry-After");
            if (ra != null) return Math.min(30_000L, Math.max(500L, (long) (Double.parseDouble(ra.trim()) * 1000)));
        } catch (Exception ignored) {}
        return Math.min(20_000L, 1500L << attempt);
    }

    private static void sleep(long ms, Config cfg) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (cfg.cancelled != null && cfg.cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            Thread.sleep(Math.min(250, Math.max(1, end - System.currentTimeMillis())));
        }
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return bos.toString(StandardCharsets.UTF_8.name());
    }
}
