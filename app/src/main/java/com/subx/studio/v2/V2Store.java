package com.subx.studio.v2;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.subx.studio.model.SubtitleCue;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class V2Store {

    public static final String STATE_QUEUED = "QUEUED";
    public static final String STATE_TRANSCRIBING = "TRANSCRIBING";
    public static final String STATE_TRANSLATING = "TRANSLATING";
    public static final String STATE_COMPLETED = "COMPLETED";
    public static final String STATE_FAILED = "FAILED";
    public static final String STATE_CANCELLED = "CANCELLED";

    public static class AiProfile {
        public String id;
        public String name;
        public String type; // "nvidia", "groq", "gemini", "custom"
        public String baseUrl;
        public String model;
        public String apiKey; // ใส่หลายคีย์คั่นด้วยจุลภาค (,) ได้
        public String testStatus;

        public JSONObject toJson(boolean includeKey) throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("type", type);
            o.put("baseUrl", baseUrl);
            o.put("model", model);
            o.put("apiKey", includeKey ? (apiKey == null ? "" : apiKey) : "");
            o.put("testStatus", testStatus == null ? "" : testStatus);
            return o;
        }

        public static AiProfile fromJson(JSONObject o) {
            AiProfile p = new AiProfile();
            p.id = o.optString("id", UUID.randomUUID().toString());
            p.name = o.optString("name", "Custom AI");
            p.type = o.optString("type", "custom");
            p.baseUrl = o.optString("baseUrl", "");
            p.model = o.optString("model", "");
            p.apiKey = o.optString("apiKey", "");
            p.testStatus = o.optString("testStatus", "");
            return p;
        }
    }

    public static class JobItem {
        public String id = UUID.randomUUID().toString();
        public String uriString;
        public String displayName;
        public boolean isSrtOnly;
        public String state = STATE_QUEUED;
        public int progress = 0;
        public int qaCheckedCount = 0;
        public int repairedCount = 0;
        public int remainingIssueCount = 0;
        public String statusDetail = "รอคิว";
        public String asrUsed = "";
        public String translatorUsed = "";
        public long updatedAt = System.currentTimeMillis();
        public boolean selected = false;
        public List<SubtitleCue> cues = new ArrayList<>();
    }

    private static final String PREF = "subx_v2_prefs";
    private static V2Store INSTANCE;

    public final List<JobItem> jobs = new ArrayList<>();
    public final List<AiProfile> profiles = new ArrayList<>();

    public String primaryProfileId = "groq";
    public String fallbackProfileId = "nvidia";
    public String qaProfileId = "nvidia";
    public String groqAsrKey = "";
    public String cloudAsrUrl = "https://54-66-213-155.sslip.io/v1/audio/transcriptions";
    public String cloudAsrKey = "subx-aws";
    public String cloudAsrModel = "sensevoice";
    public boolean useCloudAsr = true;
    public boolean useGeminiDirectTranslate = false;
    public boolean autoTranslate = true;
    public String sourceLanguage = "auto";
    public String sceneContext = "";
    public String systemMemory = "";
    public String glossaryText = "";
    public String customPrompt = DEFAULT_PROMPT;
    public String defaultExportType = "thai";
    public String defaultPrefix = "TH_";
    public boolean isServiceRunning = false;
    public volatile boolean isServicePaused = false;
    public float rmsSilenceThreshold = 0.008f;

    public static final String DEFAULT_PROMPT =
        "คุณคือนักแปลซับไตเติลมืออาชีพ\n" +
        "แปลบทสนทนาเป็นภาษาไทยที่ลื่นไหล เป็นธรรมชาติ ตรงความหมาย บริบท และน้ำเสียงของตัวละคร\n" +
        "รักษาชื่อเฉพาะ คำเรียก ความสัมพันธ์ มุกตลก และคำหยาบให้เหมาะกับต้นฉบับ ไม่แต่งเติมหรือเดาคำที่ฟังไม่ชัด\n" +
        "สำหรับเนื้อหาที่มีธีมผู้ใหญ่ ให้รักษานัยและอารมณ์ตามต้นฉบับโดยไม่เพิ่มรายละเอียดโจ่งแจ้ง\n" +
        "ถ้าเป็นงานแปล SRT ให้รักษาเลขคิวและ Timecode เดิมทุกคิว ห้ามใช้รูปแบบ [1], [2] แทนเลขคิว SRT\n" +
        "ถ้าเป็นงานถอดเสียงจากวิดีโอหรือเสียง ให้สร้าง SRT มาตรฐานพร้อมเลขคิวและ Timecode HH:MM:SS,mmm --> HH:MM:SS,mmm\n" +
        "ห้าม Markdown ห้ามคำอธิบายนอกซับ และห้ามเปลี่ยนลำดับเหตุการณ์";

    private final List<Runnable> listeners = new ArrayList<>();

    public static synchronized V2Store get(Context ctx) {
        if (INSTANCE == null) {
            INSTANCE = new V2Store();
            INSTANCE.load(ctx.getApplicationContext());
        }
        return INSTANCE;
    }

    public void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
    public void removeListener(Runnable r) { listeners.remove(r); }
    public void notifyChanged() {
        for (Runnable r : new ArrayList<>(listeners)) {
            try { r.run(); } catch (Exception ignored) {}
        }
    }

    public void ensureDefaultProfiles() {
        if (!profiles.isEmpty()) return;
        AiProfile groq = new AiProfile();
        groq.id = "groq"; groq.name = "Groq (ฟรี / เร็วมาก)"; groq.type = "groq";
        groq.baseUrl = "https://api.groq.com/openai/v1"; groq.model = "qwen/qwen3.8-27b"; groq.apiKey = "";
        profiles.add(groq);

        AiProfile nvidia = new AiProfile();
        nvidia.id = "nvidia"; nvidia.name = "NVIDIA NIM (ใส่โมเดลเองได้)"; nvidia.type = "nvidia";
        nvidia.baseUrl = "https://integrate.api.nvidia.com/v1"; nvidia.model = "meta/llama-3.3-70b-instruct"; nvidia.apiKey = "";
        profiles.add(nvidia);

        AiProfile gemini = new AiProfile();
        gemini.id = "gemini"; gemini.name = "Google Gemini"; gemini.type = "gemini";
        gemini.baseUrl = "https://generativelanguage.googleapis.com/v1beta"; gemini.model = "gemini-3.5-flash-lite"; gemini.apiKey = "";
        profiles.add(gemini);

        AiProfile numes = new AiProfile();
        numes.id = "numes"; numes.name = "numes.ai (Custom Preset)"; numes.type = "custom";
        numes.baseUrl = "https://api.numes.ai/api/v1"; numes.model = ""; numes.apiKey = "";
        profiles.add(numes);
    }

    public AiProfile findProfile(String id) {
        for (AiProfile p : profiles) if (p.id.equals(id)) return p;
        return profiles.isEmpty() ? null : profiles.get(0);
    }

    public String getEffectiveGroqKey() {
        if (groqAsrKey != null && !groqAsrKey.trim().isEmpty()) return groqAsrKey.trim();
        AiProfile g = findProfile("groq");
        return (g != null && g.apiKey != null) ? g.apiKey.trim() : "";
    }

    public void load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        primaryProfileId = sp.getString("primaryProfileId", "groq");
        fallbackProfileId = sp.getString("fallbackProfileId", "nvidia");
        qaProfileId = sp.getString("qaProfileId", fallbackProfileId);
        groqAsrKey = sp.getString("groqAsrKey", "");
        cloudAsrUrl = sp.getString("cloudAsrUrl", "https://54-66-213-155.sslip.io/v1/audio/transcriptions");
        cloudAsrKey = sp.getString("cloudAsrKey", "subx-aws");
        cloudAsrModel = sp.getString("cloudAsrModel", "sensevoice");
        useCloudAsr = sp.getBoolean("useCloudAsr", true);
        useGeminiDirectTranslate = sp.getBoolean("useGeminiDirectTranslate", false);
        autoTranslate = sp.getBoolean("autoTranslate", true);
        sourceLanguage = sp.getString("sourceLanguage", "auto");
        sceneContext = sp.getString("sceneContext", "");
        systemMemory = sp.getString("systemMemory", "");
        glossaryText = sp.getString("glossaryText", "");
        String savedPrompt = sp.getString("customPrompt", DEFAULT_PROMPT);
        // Migrate only the exact legacy built-in prompt; preserve user-authored custom prompts.
        String legacyDefaultPrompt =
            "คุณคือนักแปลซับไตเติลมืออาชีพ แปลบทสนทนาให้เป็นภาษาไทยที่ลื่นไหล เป็นธรรมชาติ ตรงบริบทและน้ำเสียงของตัวละคร\n" +
            "กฎเหล็ก: คงหมายเลขบรรทัด [1], [2], ... ให้ครบตรงตามต้นฉบับ 1:1 ห้ามรวมบรรทัด ห้ามข้าม และไม่ต้องอธิบายเพิ่ม";
        customPrompt = (savedPrompt == null || savedPrompt.trim().isEmpty() || savedPrompt.equals(legacyDefaultPrompt))
            ? DEFAULT_PROMPT : savedPrompt;
        defaultExportType = sp.getString("defaultExportType", "thai");
        defaultPrefix = sp.getString("defaultPrefix", "TH_");
        if ("th_".equals(defaultPrefix)) defaultPrefix = "TH_";

        profiles.clear();
        String pJson = sp.getString("profilesJson", "");
        if (!pJson.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(pJson);
                for (int i = 0; i < arr.length(); i++) profiles.add(AiProfile.fromJson(arr.getJSONObject(i)));
            } catch (Exception ignored) {}
        }
        ensureDefaultProfiles();
        boolean hasBedrock = false;
        for (AiProfile p : profiles) if ("bedrock_qwen".equals(p.id)) { hasBedrock = true; break; }
        if (!hasBedrock) {
            AiProfile br = new AiProfile();
            br.id = "bedrock_qwen"; br.name = "AWS Bedrock (Qwen Proxy)"; br.type = "custom";
            br.baseUrl = "https://your-aws-proxy/v1"; br.model = "qwen.qwen3-32b-v1:0"; br.apiKey = "";
            profiles.add(br);
        }
        loadJobsHistory(ctx);
    }

    public void save(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray arr = new JSONArray();
        for (AiProfile p : profiles) {
            try { arr.put(p.toJson(true)); } catch (Exception ignored) {}
        }
        sp.edit()
            .putString("primaryProfileId", primaryProfileId)
            .putString("fallbackProfileId", fallbackProfileId)
            .putString("qaProfileId", qaProfileId)
            .putString("groqAsrKey", groqAsrKey)
            .putString("cloudAsrUrl", cloudAsrUrl == null ? "" : cloudAsrUrl)
            .putString("cloudAsrKey", cloudAsrKey == null ? "" : cloudAsrKey)
            .putString("cloudAsrModel", cloudAsrModel == null ? "" : cloudAsrModel)
            .putBoolean("useCloudAsr", useCloudAsr)
            .putBoolean("useGeminiDirectTranslate", useGeminiDirectTranslate)
            .putBoolean("autoTranslate", autoTranslate)
            .putString("sourceLanguage", sourceLanguage)
            .putString("sceneContext", sceneContext)
            .putString("systemMemory", systemMemory)
            .putString("glossaryText", glossaryText)
            .putString("customPrompt", customPrompt)
            .putString("defaultExportType", defaultExportType)
            .putString("defaultPrefix", defaultPrefix)
            .putString("profilesJson", arr.toString())
            .apply();
        notifyChanged();
    }

    public synchronized void saveJobsHistory(Context ctx) {
        try {
            JSONArray arr = new JSONArray();
            int completedCount = 0;
            for (JobItem j : jobs) {
                boolean completed = STATE_COMPLETED.equals(j.state);
                if (completed && completedCount++ >= 40) continue;
                JSONObject o = new JSONObject();
                o.put("id", j.id);
                o.put("uriString", j.uriString == null ? "" : j.uriString);
                o.put("displayName", j.displayName == null ? "" : j.displayName);
                o.put("isSrtOnly", j.isSrtOnly);
                o.put("state", j.state);
                o.put("progress", j.progress);
                o.put("qaCheckedCount", j.qaCheckedCount);
                o.put("repairedCount", j.repairedCount);
                o.put("remainingIssueCount", j.remainingIssueCount);
                o.put("statusDetail", j.statusDetail == null ? "" : j.statusDetail);
                o.put("asrUsed", j.asrUsed == null ? "" : j.asrUsed);
                o.put("translatorUsed", j.translatorUsed == null ? "" : j.translatorUsed);
                o.put("updatedAt", j.updatedAt);
                JSONArray cArr = new JSONArray();
                // Completed jobs retain their editable subtitle content. In-flight jobs
                // recover subtitle cues from their atomic checkpoint file instead.
                if (completed && j.cues != null) {
                    for (SubtitleCue cue : j.cues) cArr.put(cue.toJson());
                }
                o.put("cues", cArr);
                arr.put(o);
            }
            File f = new File(ctx.getFilesDir(), "v2_jobs.json");
            File tmp = new File(ctx.getFilesDir(), "v2_jobs.json.tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(f)) {
                if (f.exists()) f.delete();
                if (!tmp.renameTo(f)) throw new IllegalStateException("บันทึกประวัติงานไม่สำเร็จ");
            }
        } catch (Exception ignored) {}
    }

    public synchronized void loadJobsHistory(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), "v2_jobs.json");
            if (!f.exists()) return;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line; while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                JobItem j = new JobItem();
                j.id = o.optString("id", UUID.randomUUID().toString());
                j.uriString = o.optString("uriString", "");
                j.displayName = o.optString("displayName", "video");
                j.isSrtOnly = o.optBoolean("isSrtOnly", false);
                j.state = o.optString("state", STATE_COMPLETED);
                j.progress = o.optInt("progress", 100);
                j.qaCheckedCount = o.optInt("qaCheckedCount", 0);
                j.repairedCount = o.optInt("repairedCount", 0);
                j.remainingIssueCount = o.optInt("remainingIssueCount", 0);
                j.statusDetail = o.optString("statusDetail", "");
                j.asrUsed = o.optString("asrUsed", "");
                j.translatorUsed = o.optString("translatorUsed", "");
                j.updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
                if (STATE_TRANSCRIBING.equals(j.state) || STATE_TRANSLATING.equals(j.state)) {
                    // A process may have been killed. Resume this item from its last
                    // checkpoint when the user starts the queue again.
                    j.state = STATE_QUEUED;
                    j.progress = 0;
                    j.statusDetail = "กู้คืนงานหลังปิดแอป · รอทำต่อจาก Checkpoint";
                }
                JSONArray cArr = o.optJSONArray("cues");
                if (cArr != null) {
                    for (int k = 0; k < cArr.length(); k++) {
                        JSONObject co = cArr.getJSONObject(k);
                        if (co.has("cueId")) j.cues.add(SubtitleCue.fromJson(co));
                        else j.cues.add(new SubtitleCue(co.optInt("i", k + 1), co.optLong("s", 0), co.optLong("e", 0), co.optString("o", ""), co.optString("t", "")));
                    }
                }
                jobs.add(j);
            }
        } catch (Exception ignored) {}
    }

    public String exportBackupJson(Context ctx, boolean includeKeys) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", "2.1.0");
        root.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        root.put("primaryProfileId", primaryProfileId);
        root.put("fallbackProfileId", fallbackProfileId);
        root.put("qaProfileId", qaProfileId);
        root.put("groqAsrKey", includeKeys ? groqAsrKey : "");
        root.put("cloudAsrUrl", cloudAsrUrl == null ? "" : cloudAsrUrl);
        root.put("cloudAsrKey", includeKeys && cloudAsrKey != null ? cloudAsrKey : "");
        root.put("cloudAsrModel", cloudAsrModel == null ? "" : cloudAsrModel);
        root.put("useCloudAsr", useCloudAsr);
        root.put("autoTranslate", autoTranslate);
        root.put("sourceLanguage", sourceLanguage);
        root.put("systemMemory", systemMemory);
        root.put("glossaryText", glossaryText);
        root.put("customPrompt", customPrompt);
        root.put("defaultExportType", defaultExportType);
        root.put("defaultPrefix", defaultPrefix);
        JSONArray arr = new JSONArray();
        for (AiProfile p : profiles) arr.put(p.toJson(includeKeys));
        root.put("profiles", arr);

        String fname = "subx_v2_backup_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".json";
        return saveTextToDownloads(ctx, "SubX_Backup", fname, "application/json", root.toString(2));
    }

    public void importBackupJson(Context ctx, Uri uri) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) sb.append(line).append("\n");
        }
        JSONObject root = new JSONObject(sb.toString());
        primaryProfileId = root.optString("primaryProfileId", primaryProfileId);
        fallbackProfileId = root.optString("fallbackProfileId", fallbackProfileId);
        qaProfileId = root.optString("qaProfileId", fallbackProfileId);
        String gk = root.optString("groqAsrKey", "");
        if (!gk.isEmpty()) groqAsrKey = gk;
        cloudAsrUrl = root.optString("cloudAsrUrl", cloudAsrUrl);
        String ck = root.optString("cloudAsrKey", "");
        if (!ck.isEmpty()) cloudAsrKey = ck;
        cloudAsrModel = root.optString("cloudAsrModel", cloudAsrModel);
        useCloudAsr = root.optBoolean("useCloudAsr", useCloudAsr);
        autoTranslate = root.optBoolean("autoTranslate", autoTranslate);
        sourceLanguage = root.optString("sourceLanguage", sourceLanguage);
        systemMemory = root.optString("systemMemory", systemMemory);
        glossaryText = root.optString("glossaryText", glossaryText);
        customPrompt = root.optString("customPrompt", customPrompt);
        defaultExportType = root.optString("defaultExportType", defaultExportType);
        defaultPrefix = root.optString("defaultPrefix", defaultPrefix);

        JSONArray arr = root.optJSONArray("profiles");
        if (arr != null && arr.length() > 0) {
            profiles.clear();
            for (int i = 0; i < arr.length(); i++) profiles.add(AiProfile.fromJson(arr.getJSONObject(i)));
        }
        ensureDefaultProfiles();
        save(ctx);
    }

    public static String saveTextToDownloads(Context ctx, String subFolder, String fileName, String mime, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + subFolder);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (u == null) throw new IllegalStateException("สร้างไฟล์ใน Downloads ไม่สำเร็จ");
            try (OutputStream os = cr.openOutputStream(u)) {
                os.write(bytes); os.flush();
            } finally {
                cv.clear(); cv.put(MediaStore.Downloads.IS_PENDING, 0); cr.update(u, cv, null, null);
            }
            return "Downloads/" + subFolder + "/" + fileName;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), subFolder);
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(bytes); }
            return f.getAbsolutePath();
        }
    }

    public static String buildSubtitleText(List<SubtitleCue> cues, String type, String format) {
        StringBuilder sb = new StringBuilder();
        if ("vtt".equalsIgnoreCase(format)) sb.append("WEBVTT\n\n");
        int idx = 1;
        for (SubtitleCue c : cues) {
            String orig = c.originalText != null ? c.originalText.trim() : "";
            String th = c.translatedText != null ? c.translatedText.trim() : "";
            // [SKIP] is a translation instruction, not permission to delete the subtitle cue.
            // Preserve the source text and original cue ID/timestamps when no Thai line is available.
            if (th.equalsIgnoreCase("[SKIP]")) th = "";
            String out;
            if ("original".equals(type)) out = !orig.isEmpty() ? orig : th;
            else if ("dual".equals(type)) out = (!orig.isEmpty() && !th.isEmpty()) ? (orig + "\n" + th) : (!th.isEmpty() ? th : orig);
            else out = !th.isEmpty() ? th : orig;
            if (out.isEmpty()) continue;
            // Do not heuristically drop subtitle cues during export; preserve source timing and sequence.

            if ("txt".equalsIgnoreCase(format)) {
                sb.append(out).append("\n");
            } else {
                if ("srt".equalsIgnoreCase(format)) sb.append(c.cueId > 0 ? c.cueId : idx).append("\n");
                idx++;
                String sep = "vtt".equalsIgnoreCase(format) ? "." : ",";
                sb.append(fmtTime(c.startMs, sep)).append(" --> ").append(fmtTime(c.endMs, sep)).append("\n")
                  .append(out).append("\n\n");
            }
        }
        return sb.toString();
    }

    public static String fmtTime(long ms, String sep) {
        if (ms < 0) ms = 0;
        long h = ms / 3600000, m = (ms % 3600000) / 60000, s = (ms % 60000) / 1000, ml = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d%s%03d", h, m, s, sep, ml);
    }

    public static List<SubtitleCue> parseSrt(String text) {
        List<SubtitleCue> list = new ArrayList<>();
        if (text == null) return list;
        String[] blocks = text.replace("\r\n", "\n").split("\n\n+");
        int idx = 1;
        for (String b : blocks) {
            String[] lines = b.trim().split("\n");
            int arrowLine = -1;
            for (int i = 0; i < lines.length; i++) if (lines[i].contains("-->")) { arrowLine = i; break; }
            if (arrowLine < 0) continue;
            String[] times = lines[arrowLine].split("-->");
            if (times.length < 2) continue;
            long st = parseTimeMs(times[0].trim()), en = parseTimeMs(times[1].trim().split("\\s+")[0]);
            StringBuilder txt = new StringBuilder();
            for (int i = arrowLine + 1; i < lines.length; i++) {
                if (txt.length() > 0) txt.append("\n");
                txt.append(lines[i].trim());
            }
            if (txt.length() > 0) {
                int cueId = idx;
                if (arrowLine > 0) {
                    try {
                        String possibleId = lines[arrowLine - 1].trim();
                        if (possibleId.matches("\\d+")) cueId = Integer.parseInt(possibleId);
                    } catch (Exception ignored) {}
                }
                list.add(new SubtitleCue(cueId, st, en, txt.toString(), ""));
                idx++;
            }
        }
        return list;
    }

    private static long parseTimeMs(String t) {
        try {
            t = t.replace('.', ',');
            String[] p = t.split(":");
            if (p.length == 3) {
                String[] sm = p[2].split(",");
                return Long.parseLong(p[0]) * 3600000L + Long.parseLong(p[1]) * 60000L
                    + Long.parseLong(sm[0]) * 1000L + (sm.length > 1 ? Long.parseLong(sm[1]) : 0L);
            }
        } catch (Exception ignored) {}
        return 0L;
    }
}
