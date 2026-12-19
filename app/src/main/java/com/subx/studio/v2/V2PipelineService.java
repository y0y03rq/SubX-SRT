package com.subx.studio.v2;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.SenseVoiceBridge;
import com.subx.studio.transcribe.SmartSpeechSegmenter;
import com.subx.studio.transcribe.StreamingAudioDecoder;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class V2PipelineService extends Service {
    public static final String ACTION_START = "com.subx.studio.v2.START";
    public static final String ACTION_CANCEL = "com.subx.studio.v2.CANCEL";
    private static final String CH_ID = "subx_v2_channel";
    private static final int NOTIF_ID = 2026;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACTION_CANCEL.equals(act)) {
            cancelled.set(true);
            return START_NOT_STICKY;
        }
        startForegroundSafe("กำลังเตรียมรันคิว SubX Studio...", 0);
        runQueue();
        return START_NOT_STICKY;
    }

    private void runQueue() {
        V2Store store = V2Store.get(this);
        if (store.isServiceRunning) return;
        cancelled.set(false);
        store.isServiceRunning = true;
        postNotify();

        executor.execute(() -> {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            PowerManager.WakeLock wl = pm != null ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "subx:v2") : null;
            if (wl != null) wl.acquire(60 * 60 * 1000L);
            try {
                // จัดลำดับคิว: .srt แปลอย่างเดียวทำก่อน แล้วตามด้วยไฟล์วิดีโอ/เสียง
                List<V2Store.JobItem> pending = new ArrayList<>();
                for (V2Store.JobItem j : store.jobs) {
                    if (V2Store.STATE_QUEUED.equals(j.state) && j.isSrtOnly) pending.add(j);
                }
                for (V2Store.JobItem j : store.jobs) {
                    if (V2Store.STATE_QUEUED.equals(j.state) && !j.isSrtOnly) pending.add(j);
                }

                for (int i = 0; i < pending.size() && !cancelled.get(); i++) {
                    V2Store.JobItem job = pending.get(i);
                    processSingleJob(store, job, i + 1, pending.size());
                }
            } finally {
                store.isServiceRunning = false;
                postNotify();
                if (wl != null && wl.isHeld()) wl.release();
                stopForeground(true);
                stopSelf();
            }
        });
    }

    private void processSingleJob(V2Store store, V2Store.JobItem job, int num, int total) {
        try {
            Uri uri = Uri.parse(job.uriString);
            if (job.isSrtOnly) {
                updateJob(job, V2Store.STATE_TRANSLATING, 15, "กำลังอ่านไฟล์ .SRT...");
                StringBuilder sb = new StringBuilder();
                try (InputStream is = getContentResolver().openInputStream(uri);
                     BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line).append("\n");
                }
                job.cues = V2Store.parseSrt(sb.toString());
                job.asrUsed = "SRT Import";
            } else {
                updateJob(job, V2Store.STATE_TRANSCRIBING, 10, "กำลังถอดเสียง (" + num + "/" + total + ")...");
                updateNotif("ถอดเสียง " + job.displayName, 20);
                List<SubtitleCue> cues = null;
                String groqKey = store.getEffectiveGroqKey();
                if (store.useCloudAsr && !groqKey.isEmpty()) {
                    try {
                        updateJob(job, V2Store.STATE_TRANSCRIBING, 25, "⚡ Groq Cloud ASR กำลังถอดเสียง...");
                        cues = GroqCloudAsrClient.transcribe(this, uri, groqKey, store.sourceLanguage);
                        job.asrUsed = "Groq Cloud ASR";
                    } catch (Exception cloudErr) {
                        updateJob(job, V2Store.STATE_TRANSCRIBING, 30, "สลับเป็น SenseVoice Offline อัตโนมัติ...");
                    }
                }
                if (cues == null) {
                    cues = runSenseVoiceOffline(uri, job);
                    job.asrUsed = "SenseVoice Offline";
                }
                job.cues = cues;
            }

            if (cancelled.get()) {
                updateJob(job, V2Store.STATE_CANCELLED, 0, "ยกเลิกโดยผู้ใช้");
                return;
            }
            int rawCount = (job.cues != null) ? job.cues.size() : 0;
            job.cues = AsrPostFilter.clean(job.cues, store.sourceLanguage);
            if (rawCount > job.cues.size()) {
                updateJob(job, V2Store.STATE_TRANSCRIBING, 58,
                    "กรองซับหลอนออก " + (rawCount - job.cues.size()) + " บรรทัด (เหลือ " + job.cues.size() + " คิวคุณภาพ)");
            }
            if (job.cues == null || job.cues.isEmpty()) {
                updateJob(job, V2Store.STATE_FAILED, 0, "ไม่พบข้อความเสียงในไฟล์นี้");
                return;
            }

            if (store.autoTranslate || job.isSrtOnly) {
                updateJob(job, V2Store.STATE_TRANSLATING, 60, "กำลังแปลเป็นภาษาไทย...");
                updateNotif("แปลภาษาไทย: " + job.displayName, 70);
                String provider = V2AiTranslator.translateAll(store, job.cues, store.sceneContext, cancelled,
                    (done, tot, pname) -> {
                        int pct = 60 + (int) ((done * 35.0) / Math.max(1, tot));
                        updateJob(job, V2Store.STATE_TRANSLATING, pct, "แปลแล้ว " + done + "/" + tot + " (" + pname + ")");
                    });
                job.translatorUsed = provider;
            }

            if (cancelled.get()) {
                updateJob(job, V2Store.STATE_CANCELLED, 0, "ยกเลิกโดยผู้ใช้");
                return;
            }

            // บันทึกอัตโนมัติลง Downloads/SubX_SRT/ ด้วย Prefix ที่ตั้งไว้
            String base = job.displayName.replaceAll("\\.[^.]+$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
            String outName = store.defaultPrefix + base + ".srt";
            String srt = V2Store.buildSubtitleText(job.cues, store.defaultExportType, "srt");
            String savedPath = V2Store.saveTextToDownloads(this, "SubX_SRT", outName, "application/x-subrip", srt);

            updateJob(job, V2Store.STATE_COMPLETED, 100, "เสร็จแล้ว · " + job.cues.size() + " บรรทัด · " + savedPath);
            store.saveJobsHistory(this);
            updateNotif("เสร็จแล้ว: " + outName, 100);
        } catch (Exception e) {
            updateJob(job, V2Store.STATE_FAILED, 0, "ผิดพลาด: " + e.getMessage());
        }
    }

    private List<SubtitleCue> runSenseVoiceOffline(Uri uri, V2Store.JobItem job) throws Exception {
        if (!SenseVoiceBridge.isModelReady(this)) {
            throw new IllegalStateException("ยังไม่ได้ดาวน์โหลดโมเดล SenseVoice (ไปที่แท็บตั้งค่า)");
        }
        List<SubtitleCue> result = new ArrayList<>();
        SmartSpeechSegmenter segmenter = new SmartSpeechSegmenter(16000);
        StreamingAudioDecoder.decodeTo16kMonoStream(this, uri, (pcm, len, progress) -> {
            if (cancelled.get()) return;
            segmenter.feed(pcm, len, (segAudio, startMs, endMs) -> {
                if (cancelled.get()) return;
                if (AsrPostFilter.isSilentChunk(segAudio, 16000)) return;
                String text = SenseVoiceBridge.transcribeChunk(this, segAudio);
                if (text != null && !text.trim().isEmpty()) {
                    result.add(new SubtitleCue(result.size() + 1, startMs, endMs, text.trim(), ""));
                }
            });
            int pct = 15 + (int) (progress * 0.40f);
            updateJob(job, V2Store.STATE_TRANSCRIBING, pct, "SenseVoice Offline " + (int) progress + "% (" + result.size() + " คิว)");
        });
        segmenter.flush((segAudio, startMs, endMs) -> {
            if (cancelled.get()) return;
            if (AsrPostFilter.isSilentChunk(segAudio, 16000)) return;
                String text = SenseVoiceBridge.transcribeChunk(this, segAudio);
            if (text != null && !text.trim().isEmpty()) {
                result.add(new SubtitleCue(result.size() + 1, startMs, endMs, text.trim(), ""));
            }
        });
        return result;
    }

    private void updateJob(V2Store.JobItem job, String st, int pct, String detail) {
        job.state = st; job.progress = pct; job.statusDetail = detail; job.updatedAt = System.currentTimeMillis();
        postNotify();
    }

    private void postNotify() { mainHandler.post(() -> V2Store.get(this).notifyChanged()); }

    private void startForegroundSafe(String msg, int pct) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "SubX Studio v2 Jobs", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification n = buildNotif(msg, pct);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotif(String msg, int pct) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotif(msg, pct));
    }

    private Notification buildNotif(String msg, int pct) {
        return new NotificationCompat.Builder(this, CH_ID)
            .setContentTitle("SubX Studio Pro v2")
            .setContentText(msg)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .build();
    }
}
