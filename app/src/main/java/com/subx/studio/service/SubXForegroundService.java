package com.subx.studio.service;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.core.app.NotificationCompat;

import com.subx.studio.core.CheckpointStore;
import com.subx.studio.core.JobDatabaseHelper;
import com.subx.studio.core.BatchQueueManager;
import com.subx.studio.export.CentralizedExportEngine;
import com.subx.studio.export.DownloadsSrtSaver;
import com.subx.studio.export.SubtitleBurnInEngine;
import com.subx.studio.memory.SystemMemoryManager;
import com.subx.studio.model.*;
import com.subx.studio.security.SecureKeyStore;
import com.subx.studio.transcribe.*;
import com.subx.studio.translate.*;
import com.subx.studio.ui.StudioSessionStore;
import com.subx.studio.ui.SubXStudioProActivity;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class SubXForegroundService extends Service {
    public static final String CHANNEL_ID = "subx_pipeline_channel";
    public static final int NOTIF_ID = 9001;
    public static final String ACTION_START_ASR = "com.subx.studio.ACTION_START_ASR";
    public static final String ACTION_START_TRANSLATE = "com.subx.studio.ACTION_START_TRANSLATE";
    public static final String ACTION_START_BATCH = "com.subx.studio.ACTION_START_BATCH";
    public static final String ACTION_START_BURNIN = "com.subx.studio.ACTION_START_BURNIN";
    public static final String ACTION_CANCEL = "com.subx.studio.ACTION_CANCEL";
    public static final String ACTION_PROGRESS_UPDATE = "com.subx.studio.ACTION_PROGRESS_UPDATE";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean isRunning = new AtomicBoolean(false);

    @Override public void onCreate() { super.onCreate(); createNotificationChannel(); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancelled.set(true);
            publishState("IDLE", 0, "กำลังยกเลิกงาน...", false);
            stopForegroundCompat(); stopSelf();
            return START_NOT_STICKY;
        }
        if (isRunning.get()) return START_NOT_STICKY;

        if (ACTION_START_ASR.equals(action)) {
            startForegroundCompat("กำลังเตรียมถอดเสียง SenseVoice...", 0);
            runAsrJob();
        } else if (ACTION_START_TRANSLATE.equals(action)) {
            startForegroundCompat("กำลังเตรียมแปลซับภาษาไทย...", 15);
            runTranslateJob();
        } else if (ACTION_START_BATCH.equals(action)) {
            startForegroundCompat("กำลังเริ่มรันคิวหลายไฟล์...", 0);
            runBatchQueueJob();
        } else if (ACTION_START_BURNIN.equals(action)) {
            boolean dual = intent.getBooleanExtra("dual_sub", false);
            startForegroundCompat("กำลังเตรียมฝังซับลงวิดีโอ (Hardsub)...", 0);
            runBurnInJob(dual);
        }
        return START_NOT_STICKY;
    }

    private void runAsrJob() {
        cancelled.set(false); isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wl = acquireWakeLock();
            StudioSessionStore s = StudioSessionStore.get();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            CheckpointStore cpStore = new CheckpointStore(this);
            if (s.selectedMediaUri == null) { publishState("IDLE", 0, "ไม่พบไฟล์สื่อ", false); finishService(wl); return; }

            String fp = CheckpointStore.computeFingerprint(s.selectedMediaUri.toString(), s.fileSizeBytes, s.selectedTrackIndex, "sensevoice-int8-vad");
            CheckpointStore.CheckpointData prev = cpStore.loadAsrCheckpoint(fp);
            long resumeMs = (prev != null && prev.lastProcessedMs > 0) ? prev.lastProcessedMs : 0L;

            TaskItem task = new TaskItem(fp, fp, s.displayName, s.selectedMediaUri.toString());
            task.fileSizeBytes = s.fileSizeBytes;
            task.selectedAudioTrack = s.selectedTrackIndex;
            task.status = TaskStatus.DECODING;
            db.upsertJob(task);

            publishState("DECODE", 5, "กำลังถอดรหัสเสียง 16kHz Mono...", true);
            AsrBenchmarkMetrics metrics = new AsrBenchmarkMetrics();
            long tStart = System.currentTimeMillis();
            List<SubtitleCue> generated = (prev != null && prev.cues != null) ? new ArrayList<>(prev.cues) : new ArrayList<>();

            try {
                StreamingAudioDecoder.decodeTo16kMonoStream(this, s.selectedMediaUri, s.selectedTrackIndex, resumeMs, cancelled, metrics,
                    (pcm, chunkStartMs) -> {
                        List<SmartSpeechSegmenter.SpeechSegment> segs = SmartSpeechSegmenter.segment(pcm, chunkStartMs);
                        long endMs = chunkStartMs + (pcm.length * 1000L) / StreamingAudioDecoder.TARGET_SAMPLE_RATE;
                        for (SmartSpeechSegmenter.SpeechSegment seg : segs) {
                            if (cancelled.get()) break;
                            SubtitleCue cue = SenseVoiceBridge.transcribeChunk(
                                getApplicationContext(), seg.pcm, seg.startMs, generated.size() + 1, 4, "auto", metrics);
                            if (cue != null) generated.add(cue);
                        }
                        cpStore.saveAsrCheckpoint(fp, endMs, generated);
                        int pct = metrics.audioDurationMs > 0 ? (int) Math.min(95, (endMs * 100L) / metrics.audioDurationMs) : 50;
                        task.status = TaskStatus.ASR_RUNNING; task.progressPercent = pct;
                        db.upsertJob(task);
                        publishState("ASR", pct, "SenseVoice+VAD: ช่วง " + (endMs / 1000) + " วิ (" + generated.size() + " cues)", true);
                    });

                metrics.endToEndTimeMs = System.currentTimeMillis() - tStart;
                s.pushUndoSnapshot();
                s.cues.clear(); s.cues.addAll(generated);
                task.status = cancelled.get() ? TaskStatus.CANCELLED : TaskStatus.COMPLETED;
                task.progressPercent = cancelled.get() ? task.progressPercent : 100;
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "INFO", "ถอดเสียงสำเร็จ " + generated.size() + " cues", metrics.toJson().toString());
                publishState(cancelled.get() ? "IDLE" : "DONE", task.progressPercent,
                    cancelled.get() ? "ยกเลิกงานแล้ว (บันทึก Checkpoint ไว้)"
                        : String.format(Locale.US, "เสร็จสิ้น! ได้ %d Cues • RTF %.2fx", generated.size(), metrics.getRtf()), false);
            } catch (Exception e) {
                task.status = TaskStatus.FAILED; task.errorMessage = e.getMessage();
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "ERROR", "ถอดเสียงไม่สำเร็จ", e.toString());
                publishState("IDLE", 0, "เกิดข้อผิดพลาด: " + e.getMessage(), false);
            } finally { finishService(wl); }
        });
    }

    private void runTranslateJob() {
        cancelled.set(false); isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wl = acquireWakeLock();
            StudioSessionStore s = StudioSessionStore.get();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            try {
                SharedPreferences prefs = getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
                String provider = prefs.getString("provider", "groq");
                String apiKey = new SecureKeyStore(this).getActiveKey(provider);
                if (apiKey.isEmpty()) { publishState("IDLE", 0, "กรุณาใส่ API Key ในแท็บ Settings ก่อน", false); return; }

                publishState("TRANSLATE", 35, "กำลังแปลซับภาษาไทย + เกลาภาษาธรรมชาติ...", true);
                SystemMemoryManager.CompiledPromptResult mem = new SystemMemoryManager(this).compileForTranslation("Global", 4000);
                TranslationEngine.Config cfg = new TranslationEngine.Config();
                cfg.baseUrl = "gemini".equals(provider)
                    ? "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
                    : "https://api.groq.com/openai/v1/chat/completions";
                cfg.apiKey = apiKey;
                cfg.model = prefs.getString("model", "llama-3.3-70b-versatile");
                cfg.systemPrompt = mem.prompt;

                s.pushUndoSnapshot();
                TranslationEngine.TranslationResult res = new TranslationEngine().translateCues(s.cues, cfg);
                ThaiNaturalizerBridge.polishAll(s.cues);
                String msg = "แปลและเกลาภาษาสำเร็จ " + res.translatedCount + " บรรทัด"
                    + (res.isPartialWarning() ? " (ตกหล่น " + res.missingCount + ")" : "");
                db.appendLog("translate", s.displayName, "TRANSLATE", res.isPartialWarning() ? "WARN" : "INFO", msg, "provider=" + provider);
                publishState("DONE", 100, msg, false);
            } catch (Exception e) {
                db.appendLog("translate", s.displayName, "TRANSLATE", "ERROR", "แปลไม่สำเร็จ", e.toString());
                publishState("IDLE", 0, "แปลไม่สำเร็จ: " + e.getMessage(), false);
            } finally { finishService(wl); }
        });
    }

    
    private void runBatchQueueJob() {
        cancelled.set(false); isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wl = acquireWakeLock();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            int processed = 0;
            try {
                while (!cancelled.get()) {
                    BatchQueueManager.QueueEntry entry = BatchQueueManager.get().pollNextPending();
                    if (entry == null) break;
                    processed++;
                    StudioSessionStore s = StudioSessionStore.get();
                    s.selectedMediaUri = entry.uri;
                    s.displayName = entry.displayName;
                    s.fileSizeBytes = entry.fileSizeBytes;
                    s.selectedTrackIndex = 0;

                    final int currentQueueIdx = processed;
                    publishState("ASR", 10, "คิว #" + currentQueueIdx + ": " + entry.displayName, true);
                    AsrBenchmarkMetrics metrics = new AsrBenchmarkMetrics();
                    List<SubtitleCue> generated = new ArrayList<>();
                    try {
                        StreamingAudioDecoder.decodeTo16kMonoStream(this, entry.uri, 0, 0L, cancelled, metrics,
                            (pcm, chunkStartMs) -> {
                                List<SmartSpeechSegmenter.SpeechSegment> segs = SmartSpeechSegmenter.segment(pcm, chunkStartMs);
                                long endMs = chunkStartMs + (pcm.length * 1000L) / StreamingAudioDecoder.TARGET_SAMPLE_RATE;
                                for (SmartSpeechSegmenter.SpeechSegment seg : segs) {
                                    if (cancelled.get()) break;
                                    SubtitleCue cue = SenseVoiceBridge.transcribeChunk(
                                        getApplicationContext(), seg.pcm, seg.startMs, generated.size() + 1, 4, "auto", metrics);
                                    if (cue != null) generated.add(cue);
                                }
                                int pct = metrics.audioDurationMs > 0 ? (int) Math.min(95, (endMs * 100L) / metrics.audioDurationMs) : 50;
                                publishState("ASR", pct, "คิว #" + currentQueueIdx + " (" + entry.displayName + "): " + generated.size() + " cues", true);
                            });
                        s.cues.clear();
                        s.cues.addAll(generated);
                        SharedPreferences bPrefs = getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
                        boolean autoTr = bPrefs.getBoolean("batch_auto_translate", true);
                        boolean useTranslated = false;
                        if (autoTr && !generated.isEmpty() && !cancelled.get()) {
                            String provider = bPrefs.getString("provider", "groq");
                            String apiKey = new SecureKeyStore(this).getActiveKey(provider);
                            if (apiKey != null && !apiKey.isEmpty()) {
                                try {
                                    publishState("TRANSLATE", 96, "คิว #" + currentQueueIdx + " กำลังแปลไทย + เกลาภาษา...", true);
                                    SystemMemoryManager.CompiledPromptResult mem = new SystemMemoryManager(this).compileForTranslation("Global", 4000);
                                    TranslationEngine.Config cfg = new TranslationEngine.Config();
                                    cfg.baseUrl = "gemini".equals(provider)
                                        ? "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
                                        : "https://api.groq.com/openai/v1/chat/completions";
                                    cfg.apiKey = apiKey;
                                    cfg.model = bPrefs.getString("model", "llama-3.3-70b-versatile");
                                    cfg.systemPrompt = mem.prompt;
                                    new TranslationEngine().translateCues(generated, cfg);
                                    ThaiNaturalizerBridge.polishAll(generated);
                                    useTranslated = true;
                                } catch (Exception trEx) {
                                    db.appendLog("batch_" + processed, entry.displayName, "BATCH_TR", "WARN", "แปลไม่สำเร็จ บันทึกซับต้นฉบับแทน", trEx.toString());
                                }
                            }
                        }
                        String srt = CentralizedExportEngine.buildSrt(generated, useTranslated);
                        String safeName = DownloadsSrtSaver.saveSrtToDownloads(getApplicationContext(), entry.displayName, srt);
                        entry.status = cancelled.get() ? "PENDING" : "DONE";
                        db.appendLog("batch_" + processed, entry.displayName, "BATCH", "INFO", "คิวสำเร็จ " + generated.size() + " cues", safeName);
                    } catch (Exception ex) {
                        entry.status = "FAILED";
                        db.appendLog("batch_" + processed, entry.displayName, "BATCH", "ERROR", "คิวผิดพลาด: " + ex.getMessage(), ex.toString());
                    }
                }
                publishState(cancelled.get() ? "IDLE" : "DONE", 100,
                    cancelled.get() ? "ยกเลิกคิวแล้ว" : "ประมวลผลคิวครบ " + processed + " ไฟล์แล้ว (บันทึก SRT ที่ Downloads/SubX_SRT/)", false);
            } finally { finishService(wl); }
        });
    }

    
    private void runBurnInJob(boolean dualSub) {
        cancelled.set(false); isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wl = acquireWakeLock();
            StudioSessionStore s = StudioSessionStore.get();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            try {
                if (s.selectedMediaUri == null || s.cues.isEmpty()) {
                    publishState("IDLE", 0, "กรุณาเลือกวิดีโอและมีซับก่อนฝังซับ", false);
                    return;
                }
                publishState("EXPORT", 5, "กำลังฝังซับลงวิดีโอ (Hardsub MP4)...", true);
                String savedPath = SubtitleBurnInEngine.burnInToDownloads(
                    getApplicationContext(), s.selectedMediaUri, s.displayName,
                    new ArrayList<>(s.cues), dualSub, cancelled,
                    (pct, detail) -> publishState("EXPORT", pct, detail, true));
                db.appendLog("burnin", s.displayName, "BURNIN", "INFO", "ฝังซับลงวิดีโอสำเร็จ", savedPath);
                publishState("DONE", 100, "ฝังซับสำเร็จ! บันทึกที่: " + savedPath, false);
            } catch (Exception e) {
                db.appendLog("burnin", s.displayName, "BURNIN", "ERROR", "ฝังซับไม่สำเร็จ", e.toString());
                publishState("IDLE", 0, "ฝังซับไม่สำเร็จ: " + e.getMessage(), false);
            } finally { finishService(wl); }
        });
    }

    private void publishState(String stage, int percent, String detail, boolean active) {
        StudioSessionStore s = StudioSessionStore.get();
        s.activeStage = stage; s.progressPercent = percent; s.statusDetail = detail;
        if (active) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(detail, percent));
        }
        Intent b = new Intent(ACTION_PROGRESS_UPDATE);
        b.setPackage(getPackageName());
        b.putExtra("stage", stage); b.putExtra("percent", percent); b.putExtra("detail", detail); b.putExtra("active", active);
        sendBroadcast(b);
    }

    private void startForegroundCompat(String text, int progress) {
        Notification n = buildNotification(text, progress);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIF_ID, n);
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
    }

    private void finishService(PowerManager.WakeLock wl) {
        isRunning.set(false);
        if (wl != null && wl.isHeld()) { try { wl.release(); } catch (Exception ignored) {} }
        stopForegroundCompat(); stopSelf();
    }

    private PowerManager.WakeLock acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SubXStudio:PipelineLock");
                wl.acquire(60 * 60 * 1000L);
                return wl;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Notification buildNotification(String text, int progress) {
        PendingIntent openPi = PendingIntent.getActivity(this, 0, new Intent(this, SubXStudioProActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent cancelPi = PendingIntent.getService(this, 1,
            new Intent(this, SubXForegroundService.class).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SubX Studio Pro").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(openPi)
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(100, progress, progress == 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "ยกเลิก", cancelPi).build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "SubX Processing", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
