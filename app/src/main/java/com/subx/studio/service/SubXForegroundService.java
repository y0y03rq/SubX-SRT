package com.subx.studio.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import com.subx.studio.core.CheckpointStore;
import com.subx.studio.core.JobDatabaseHelper;
import com.subx.studio.memory.SystemMemoryManager;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.model.TaskItem;
import com.subx.studio.model.TaskStatus;
import com.subx.studio.security.SecureKeyStore;
import com.subx.studio.transcribe.AsrBenchmarkMetrics;
import com.subx.studio.transcribe.StreamingAudioDecoder;
import com.subx.studio.translate.TranslationEngine;
import com.subx.studio.ui.StudioSessionStore;
import com.subx.studio.ui.SubXStudioProActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class SubXForegroundService extends Service {
    public static final String CHANNEL_ID = "subx_pipeline_channel";
    public static final int NOTIF_ID = 9001;

    public static final String ACTION_START_ASR = "com.subx.studio.ACTION_START_ASR";
    public static final String ACTION_START_TRANSLATE = "com.subx.studio.ACTION_START_TRANSLATE";
    public static final String ACTION_CANCEL = "com.subx.studio.ACTION_CANCEL";
    public static final String ACTION_PROGRESS_UPDATE = "com.subx.studio.ACTION_PROGRESS_UPDATE";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean isRunning = new AtomicBoolean(false);

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();

        if (ACTION_CANCEL.equals(action)) {
            cancelled.set(true);
            publishState("IDLE", 0, "กำลังยกเลิกงาน...", false);
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (isRunning.get()) {
            publishState(StudioSessionStore.get().activeStage, StudioSessionStore.get().progressPercent,
                "มีงานกำลังทำงานอยู่แล้ว กรุณารอสักครู่หรือกดยกเลิก", true);
            return START_NOT_STICKY;
        }

        if (ACTION_START_ASR.equals(action)) {
            startForegroundCompat("กำลังเตรียมถอดเสียง (ASR)...", 0);
            runAsrJob();
        } else if (ACTION_START_TRANSLATE.equals(action)) {
            startForegroundCompat("กำลังเตรียมแปลซับภาษาไทย...", 15);
            runTranslateJob();
        }

        return START_NOT_STICKY;
    }

    private void runAsrJob() {
        cancelled.set(false);
        isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wakeLock = acquireWakeLock();
            StudioSessionStore s = StudioSessionStore.get();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            CheckpointStore cpStore = new CheckpointStore(this);

            if (s.selectedMediaUri == null) {
                publishState("IDLE", 0, "ไม่พบไฟล์สื่อที่เลือก", false);
                finishService(wakeLock);
                return;
            }

            String fp = CheckpointStore.computeFingerprint(
                s.selectedMediaUri.toString(), s.fileSizeBytes, s.selectedTrackIndex, "sensevoice-int8");
            CheckpointStore.CheckpointData prev = cpStore.loadAsrCheckpoint(fp);
            long resumeFromMs = (prev != null && prev.lastProcessedMs > 0) ? prev.lastProcessedMs : 0L;

            TaskItem task = new TaskItem(fp, fp, s.displayName, s.selectedMediaUri.toString());
            task.fileSizeBytes = s.fileSizeBytes;
            task.selectedAudioTrack = s.selectedTrackIndex;
            task.status = TaskStatus.DECODING;
            db.upsertJob(task);

            publishState("DECODE", 5, resumeFromMs > 0
                ? "กู้คืนจาก Checkpoint นาทีที่ " + (resumeFromMs / 60000) + "..."
                : "กำลังถอดรหัสเสียงแบบ Streaming 16kHz Mono...", true);

            AsrBenchmarkMetrics metrics = new AsrBenchmarkMetrics();
            long tStart = System.currentTimeMillis();
            List<SubtitleCue> generated = (prev != null && prev.cues != null)
                ? new ArrayList<>(prev.cues) : new ArrayList<>();

            try {
                StreamingAudioDecoder.decodeTo16kMonoStream(
                    this, s.selectedMediaUri, s.selectedTrackIndex, resumeFromMs, cancelled, metrics,
                    (pcm, chunkStartMs) -> {
                        int idx = generated.size() + 1;
                        long endMs = chunkStartMs + (pcm.length * 1000L) / StreamingAudioDecoder.TARGET_SAMPLE_RATE;
                        generated.add(new SubtitleCue(idx, chunkStartMs, endMs,
                            "[Segment #" + idx + " decoded " + (pcm.length / 16000) + "s]", ""));
                        cpStore.saveAsrCheckpoint(fp, endMs, generated);

                        int pct = metrics.audioDurationMs > 0
                            ? (int) Math.min(95, (endMs * 100L) / metrics.audioDurationMs) : 50;
                        task.status = TaskStatus.ASR_RUNNING;
                        task.progressPercent = pct;
                        db.upsertJob(task);
                        publishState("ASR", pct, "กำลังประมวลผลช่วง " + (endMs / 1000) + " วิ (" + generated.size() + " cues)", true);
                    });

                metrics.endToEndTimeMs = System.currentTimeMillis() - tStart;
                s.pushUndoSnapshot();
                s.cues.clear();
                s.cues.addAll(generated);

                task.status = cancelled.get() ? TaskStatus.CANCELLED : TaskStatus.COMPLETED;
                task.progressPercent = cancelled.get() ? task.progressPercent : 100;
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "INFO",
                    "ถอดเสียงสำเร็จ " + generated.size() + " cues", metrics.toJson().toString());

                if (cancelled.get()) {
                    publishState("IDLE", task.progressPercent, "ยกเลิกงานแล้ว (บันทึก Checkpoint ไว้เรียบร้อย)", false);
                } else {
                    publishState("DONE", 100, String.format(Locale.US,
                        "เสร็จสิ้น! ได้ %d Cues • RTF %.2fx (เปิดแท็บ Studio เพื่อตรวจซับ)",
                        generated.size(), metrics.getRtf()), false);
                }
            } catch (Exception e) {
                task.status = TaskStatus.FAILED;
                task.errorMessage = e.getMessage();
                db.upsertJob(task);
                db.appendLog(fp, s.displayName, "ASR", "ERROR", "ถอดเสียงไม่สำเร็จ", e.toString());
                publishState("IDLE", 0, "เกิดข้อผิดพลาด: " + e.getMessage(), false);
            } finally {
                finishService(wakeLock);
            }
        });
    }

    private void runTranslateJob() {
        cancelled.set(false);
        isRunning.set(true);
        executor.execute(() -> {
            PowerManager.WakeLock wakeLock = acquireWakeLock();
            StudioSessionStore s = StudioSessionStore.get();
            JobDatabaseHelper db = new JobDatabaseHelper(this);
            try {
                SharedPreferences prefs = getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
                String provider = prefs.getString("provider", "groq");
                String apiKey = new SecureKeyStore(this).getActiveKey(provider);
                if (apiKey.isEmpty()) {
                    publishState("IDLE", 0, "กรุณาใส่ API Key ในแท็บ Settings ก่อนแปลครับ", false);
                    return;
                }

                publishState("TRANSLATE", 35, "กำลังแปลซับภาษาไทยแบบ Batch + ตรวจ Cue ID...", true);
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
                String msg = "แปลสำเร็จ " + res.translatedCount + " บรรทัด"
                    + (res.isPartialWarning() ? " (เตือน: ตกหล่น " + res.missingCount + ")" : "");
                db.appendLog("translate", s.displayName, "TRANSLATE",
                    res.isPartialWarning() ? "WARN" : "INFO", msg, "provider=" + provider);
                publishState("DONE", 100, msg, false);
            } catch (Exception e) {
                db.appendLog("translate", s.displayName, "TRANSLATE", "ERROR", "แปลซับไม่สำเร็จ", e.toString());
                publishState("IDLE", 0, "แปลไม่สำเร็จ: " + e.getMessage(), false);
            } finally {
                finishService(wakeLock);
            }
        });
    }

    private void publishState(String stage, int percent, String detail, boolean active) {
        StudioSessionStore s = StudioSessionStore.get();
        s.activeStage = stage;
        s.progressPercent = percent;
        s.statusDetail = detail;

        if (active) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(detail, percent));
        }

        Intent b = new Intent(ACTION_PROGRESS_UPDATE);
        b.setPackage(getPackageName());
        b.putExtra("stage", stage);
        b.putExtra("percent", percent);
        b.putExtra("detail", detail);
        b.putExtra("active", active);
        sendBroadcast(b);
    }

    private void startForegroundCompat(String text, int progress) {
        Notification notif = buildNotification(text, progress);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    private void finishService(PowerManager.WakeLock wl) {
        isRunning.set(false);
        if (wl != null && wl.isHeld()) {
            try { wl.release(); } catch (Exception ignored) {}
        }
        stopForegroundCompat();
        stopSelf();
    }

    private PowerManager.WakeLock acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SubXStudio:PipelineLock");
                wl.acquire(60 * 60 * 1000L); // สูงสุด 1 ชม. ป้องกันแบตหมดค้าง
                return wl;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Notification buildNotification(String text, int progress) {
        Intent openIntent = new Intent(this, SubXStudioProActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent cancelIntent = new Intent(this, SubXForegroundService.class).setAction(ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getService(
            this, 1, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SubX Studio Pro")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "ยกเลิก", cancelPi)
            .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "SubX Background Processing", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("แสดงความคืบหน้าการถอดเสียงและแปลซับไตเติลเบื้องหลัง");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
