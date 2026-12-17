package com.subx.studio.core;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import com.subx.studio.model.*;
import com.subx.studio.transcribe.*;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class QueueManager {
    public interface Listener { void onStateChanged(int pct, String status, String queueSummary); }
    private static final QueueManager INSTANCE = new QueueManager();
    public static QueueManager get() { return INSTANCE; }

    private final List<Uri> uris = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile int lastPct = 0;
    private volatile String lastStatus = "พร้อมทำงาน (SenseVoice Offline + ตรวจจับภาษา → แปลไทย)";
    private volatile Listener listener;

    public synchronized void setListener(Listener l) { this.listener = l; if (l != null) notifyUi(); }
    public synchronized void addFiles(List<Uri> u, List<String> n) {
        for (int i = 0; i < u.size(); i++) if (!uris.contains(u.get(i))) { uris.add(u.get(i)); names.add(n.get(i)); }
        notifyUi();
    }
    public synchronized void clearQueue() {
        if (running.get()) return;
        uris.clear(); names.clear(); lastPct = 0; lastStatus = "ล้างคิวเรียบร้อยแล้ว"; notifyUi();
    }
    public synchronized int size() { return uris.size(); }
    public boolean isRunning() { return running.get(); }

    public synchronized String summaryText() {
        if (uris.isEmpty()) return "ยังไม่ได้เลือกไฟล์ (เลือกหลายไฟล์พร้อมกัน หรือกดเลือกซ้ำเพื่อเพิ่มต่อคิว)";
        StringBuilder sb = new StringBuilder("คิวงานทั้งหมด " + uris.size() + " ไฟล์ (ทำทีละไฟล์):\n");
        for (int i = 0; i < Math.min(names.size(), 6); i++) sb.append("• ").append(names.get(i)).append("\n");
        if (names.size() > 6) sb.append("... และอีก ").append(names.size() - 6).append(" ไฟล์");
        return sb.toString().trim();
    }

    public void pauseOrCancel(Context ctx, boolean stopSvc) {
        cancelled.set(true);
        lastStatus = stopSvc ? "กำลังยกเลิกคิวงาน..." : "กำลังพักงาน (บันทึก Checkpoint แล้ว)...";
        if (stopSvc) SubXForegroundService.stop(ctx.getApplicationContext());
        notifyUi();
    }

    public boolean start(Context ctx, int engineMode, String engineName, String lang, boolean doTranslate) {
        final List<Uri> runUris; final List<String> runNames;
        synchronized (this) {
            if (uris.isEmpty() || running.getAndSet(true)) return false;
            runUris = new ArrayList<>(uris); runNames = new ArrayList<>(names);
        }
        cancelled.set(false);
        final Context appCtx = ctx.getApplicationContext();
        SubXForegroundService.start(appCtx, "กำลังประมวลผลคิว " + runUris.size() + " ไฟล์...");

        exec.execute(() -> {
            PrefsManager prefs = new PrefsManager(appCtx);
            JobDatabaseHelper db = new JobDatabaseHelper(appCtx);
            ModelManager mm = new ModelManager(appCtx);
            SenseVoiceEngine svEngine = null;
            int doneOk = 0;
            try {
                for (int i = 0; i < runUris.size(); i++) {
                    if (cancelled.get()) break;
                    Uri uri = runUris.get(i); String name = runNames.get(i);
                    String prefix = "[" + (i + 1) + "/" + runUris.size() + "] " + name + " — ";
                    String fp = "fp_" + System.currentTimeMillis() + "_" + i;
                    db.upsertJob(name, fp, engineName, 5, "RUNNING");
                    try {
                        List<SubtitleCue> cues = new ArrayList<>();
                        if (name.toLowerCase().endsWith(".srt")) {
                            update(appCtx, 15, prefix + "กำลังอ่านไฟล์ .srt...");
                            try (InputStream is = appCtx.getContentResolver().openInputStream(uri)) {
                                int seq = 0;
                                for (SrtFile.Cue c : SrtFile.parse(is)) cues.add(new SubtitleCue(++seq, c.startMs, c.endMs, c.text, ""));
                            }
                        } else if (engineMode == 1) {
                            update(appCtx, 25, prefix + "กำลังถอดเสียงผ่าน Custom ASR API...");
                            cues = GroqWhisperClient.transcribeCustom(appCtx, uri, lang, prefs, cancelled,
                                    (ch, cnt) -> update(appCtx, Math.min(75, 25 + ch * 10), prefix + "Custom ASR ท่อน " + ch + " (" + cnt + " ประโยค)"));
                        } else if (engineMode == 0 && !"th".equalsIgnoreCase(lang)) {
                            if (svEngine == null) {
                                if (!mm.isReady()) {
                                    update(appCtx, 5, prefix + "กำลังโหลดโมเดล SenseVoice (~239MB ครั้งแรก)...");
                                    ModelManager.Cb dlCb = new ModelManager.Cb() {
                                        @Override public void onProgress(float r, String note) { update(appCtx, (r >= 0 && r <= 1f) ? Math.max(5, (int) (r * 35)) : 15, "โหลดโมเดล: " + note); }
                                        @Override public boolean isCancelled() { return cancelled.get(); }
                                    };
                                    try { mm.downloadAll(false, dlCb); }
                                    catch (Exception e) { if (cancelled.get()) throw e; update(appCtx, 10, "สลับไปโหลด Mirror..."); mm.downloadAll(true, dlCb); }
                                }
                                mm.extractVadFromAssets();
                                update(appCtx, 40, prefix + "กำลังเตรียม SenseVoice Offline...");
                                svEngine = EngineHolder.asr(appCtx, mm, Math.max(1, prefs.getCpuThreads()), lang);
                            } else svEngine.resetForNextFile();
                            if (cancelled.get()) break;
                            final SenseVoiceEngine eng = svEngine; final int[] seq = {0}; final List<SubtitleCue> out = cues;
                            update(appCtx, 45, prefix + "กำลังถอดเสียง (SenseVoice Offline)...");
                            AudioDecoder.decodeStream(appCtx, uri, 60, (pcm, startSample) -> {
                                if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
                                for (SenseVoiceEngine.Segment s : eng.feed(pcm))
                                    if (s.text != null && !s.text.trim().isEmpty()) out.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                                update(appCtx, Math.min(75, 45 + (int) (30 * (1.0 - Math.exp(-eng.fedSeconds() / 240.0)))),
                                        prefix + "ถอดเสียงแล้ว " + eng.fedSeconds() + " วิ (" + out.size() + " ประโยค)");
                            });
                            for (SenseVoiceEngine.Segment s : eng.finish())
                                if (s.text != null && !s.text.trim().isEmpty()) cues.add(new SubtitleCue(++seq[0], s.startMs, s.endMs, s.text.trim(), ""));
                        } else {
                            update(appCtx, 25, prefix + "กำลังถอดเสียงผ่าน Groq Whisper...");
                            cues = GroqWhisperClient.transcribe(appCtx, uri, lang, prefs, cancelled,
                                    (ch, cnt) -> update(appCtx, Math.min(75, 25 + ch * 10), prefix + "Groq Whisper ท่อน " + ch + " (" + cnt + " ประโยค)"));
                        }

                        boolean translated = false;
                        if (doTranslate && !cancelled.get() && !cues.isEmpty()) {
                            String det = BatchTranslator.detectLanguage(cues);
                            if ("ไทย".equals(det)) update(appCtx, 92, prefix + "ตรวจพบภาษาไทยอยู่แล้ว — บันทึกทันที");
                            else {
                                update(appCtx, 78, prefix + "ตรวจพบภาษา" + det + " → กำลังแปลไทย...");
                                translated = BatchTranslator.translateAll(appCtx, name, prefs, cues, cancelled, (d, t, res) ->
                                        update(appCtx, 78 + (int) (20.0 * d / Math.max(1, t)), prefix + "[" + det + "→ไทย] " + d + "/" + t));
                            }
                        }

                        SubXSession.CUES.clear(); SubXSession.CUES.addAll(cues);
                        SubXSession.SOURCE_NAME = name.replaceAll("\\.[^.]+$", "");
                        String outSrt = SubtitleExporter.export(cues, SubtitleExporter.Format.SRT,
                                translated ? SubtitleExporter.Mode.THAI : SubtitleExporter.Mode.ORIGINAL, null);
                        String savedAt = AutoSaver.saveSrt(appCtx, name, outSrt);
                        db.upsertJob(name, fp, engineName, 100, "DONE");
                        doneOk++;
                        update(appCtx, 100, prefix + "เสร็จแล้ว! บันทึกที่ " + savedAt);
                    } catch (Throwable err) {
                        db.upsertJob(name, fp, engineName, 0, "ERROR");
                        update(appCtx, 0, prefix + "ข้าม/หยุด (" + err.getMessage() + ")");
                        if (cancelled.get()) break;
                    }
                }
                EngineHolder.hintGc();
                update(appCtx, 100, "จบคิวทั้งหมด! สำเร็จ " + doneOk + "/" + runUris.size() + " ไฟล์ (Download/SubXStudio/)");
            } finally {
                running.set(false); SubXForegroundService.stop(appCtx); notifyUi();
            }
        });
        return true;
    }

    private void update(Context ctx, int pct, String msg) { lastPct = pct; lastStatus = msg; SubXForegroundService.update(ctx, pct, msg); notifyUi(); }
    private void notifyUi() {
        Listener l = this.listener;
        if (l != null) {
            int p = lastPct; String st = lastStatus, sum = summaryText();
            main.post(() -> { Listener cur = this.listener; if (cur != null) cur.onStateChanged(p, st, sum); });
        }
    }
}
