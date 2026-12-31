package com.subx.studio.v2;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.SenseVoiceBridge;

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
    public static final String ACTION_PAUSE = "com.subx.studio.v2.PAUSE";
    public static final String ACTION_RESUME = "com.subx.studio.v2.RESUME";
    private static final String CH_ID = "subx_v2_channel";
    private static final int NOTIF_ID = 2026;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        V2Store store = V2Store.get(this);
        if (ACTION_PAUSE.equals(act)) {
            paused.set(true);
            store.isServicePaused = true;
            postNotify();
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME.equals(act)) {
            paused.set(false);
            store.isServicePaused = false;
            postNotify();
            return START_NOT_STICKY;
        }
        if (ACTION_CANCEL.equals(act)) {
            cancelled.set(true);
            paused.set(false);
            store.isServicePaused = false;
            postNotify();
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
        paused.set(false);
        store.isServicePaused = false;
        store.isServiceRunning = true;
        postNotify();

        executor.execute(() -> {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            PowerManager.WakeLock wl = pm != null ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "subx:v2") : null;
            if (wl != null) wl.acquire(60 * 60 * 1000L);
            try {
                List<V2Store.JobItem> pending = new ArrayList<>();
                for (V2Store.JobItem j : store.jobs) if (V2Store.STATE_QUEUED.equals(j.state) && j.isSrtOnly) pending.add(j);
                for (V2Store.JobItem j : store.jobs) if (V2Store.STATE_QUEUED.equals(j.state) && !j.isSrtOnly) pending.add(j);

                for (int i = 0; i < pending.size() && !cancelled.get(); i++) {
                    processSingleJob(store, pending.get(i), i + 1, pending.size());
                }
            } finally {
                store.isServicePaused = false;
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
            awaitIfPaused();
            Uri uri = Uri.parse(job.uriString);
            boolean skippedAsrFromCkpt = false;
            boolean usedGeminiDirect = false;
            if (job.cues == null || job.cues.isEmpty()) {
                List<SubtitleCue> ckpt = SrtAutoRepair.loadCheckpoint(this, job);
                if (ckpt != null && !ckpt.isEmpty()) {
                    job.cues = ckpt;
                    skippedAsrFromCkpt = true;
                    updateJob(job, V2Store.STATE_TRANSLATING, 55, "กู้คืน Checkpoint เดิม (" + ckpt.size() + " บรรทัด) ทำต่ออัตโนมัติ...");
                }
            }
            if (skippedAsrFromCkpt) {
                // ใช้ข้อมูลจาก Checkpoint เดิมข้ามขั้นตอนถอดเสียง
            } else if (!job.isSrtOnly && store.useGeminiDirectTranslate) {
                updateJob(job, V2Store.STATE_TRANSCRIBING, 10, "✨ Gemini Live Translate (" + num + "/" + total + ")...");
                job.cues = GeminiDirectTranslateClient.transcribeAndTranslate(this, uri, store, cancelled,
                    (ch, totCh) -> { awaitIfPaused(); updateJob(job, V2Store.STATE_TRANSCRIBING,
                        15 + (int) ((ch * 75.0) / Math.max(1, totCh)),
                        "✨ Gemini Live Translate ท่อน " + ch + "/" + totCh + "..."); });
                job.asrUsed = "Gemini Live Translate";
                job.translatorUsed = "Gemini Live Translate";
                usedGeminiDirect = true;
                SrtAutoRepair.saveCheckpoint(this, job);
            } else if (job.isSrtOnly) {
                updateJob(job, V2Store.STATE_TRANSLATING, 15, "กำลังอ่านไฟล์ .SRT...");
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    job.cues = SrtAutoRepair.safeParseSrt(is);
                }
                job.asrUsed = "SRT Import";
            } else {
                updateJob(job, V2Store.STATE_TRANSCRIBING, 10, "กำลังถอดเสียง (" + num + "/" + total + ")...");
                updateNotif("ถอดเสียง " + job.displayName, 20);
                List<SubtitleCue> cues = null;
                String groqKey = store.getEffectiveGroqKey();
                String customCloudUrl = (store.cloudAsrUrl != null) ? store.cloudAsrUrl.trim() : "";
                if (store.useCloudAsr && (!customCloudUrl.isEmpty() || !groqKey.isEmpty())) {
                    try {
                        cues = GroqCloudAsrClient.transcribe(this, uri, groqKey, store.sourceLanguage, cancelled,
                            (ch, totCh) -> { awaitIfPaused(); updateJob(job, V2Store.STATE_TRANSCRIBING,
                                15 + (int) ((ch * 35.0) / Math.max(1, totCh)),
                                "⚡ Groq Cloud ASR ท่อน " + ch + "/" + totCh + "..."); });
                        job.asrUsed = "Groq Cloud ASR";
                    } catch (Exception cloudErr) {
                        updateJob(job, V2Store.STATE_TRANSCRIBING, 25, "Cloud ASR ผิดพลาด: " + cloudErr.getMessage());
                    }
                }
                // An HTTP-success response can still contain zero segments. Treat that as an
                // empty ASR result, not as proof that the source file has no speech.
                if ((cues == null || cues.isEmpty()) && !cancelled.get()) {
                    V2Store.AiProfile gemFb = store.findProfile("gemini");
                    if (gemFb != null && gemFb.apiKey != null && !gemFb.apiKey.trim().isEmpty()) {
                        updateJob(job, V2Store.STATE_TRANSCRIBING, 30,
                            "⚠️ Cloud ASR ไม่ส่งข้อความ สลับไปลอง Gemini อัตโนมัติ...");
                        cues = GeminiDirectTranslateClient.transcribeAndTranslate(this, uri, store, cancelled,
                            (ch, totCh) -> { awaitIfPaused(); updateJob(job, V2Store.STATE_TRANSCRIBING, 30 + (int)((ch * 55.0) / Math.max(1, totCh)), "✨ Gemini Fallback ท่อน " + ch + "/" + totCh + "..."); });
                        job.asrUsed = "Gemini Live (Auto-Fallback)";
                        job.translatorUsed = "Gemini Live (Auto-Fallback)";
                        usedGeminiDirect = true;
                    } else {
                        throw new IllegalStateException("Cloud ASR ส่งผลลัพธ์ว่าง (0 segments) — ยังสรุปไม่ได้ว่าไฟล์ไม่มีเสียงพูด กรุณาลองเปลี่ยนโมเดล/ภาษา หรือเลือก Gemini Fallback");
                    }
                }
                job.cues = cues;
            }

            if (cancelled.get()) {
                updateJob(job, V2Store.STATE_CANCELLED, 0, "ยกเลิกโดยผู้ใช้");
                return;
            }

            List<SubtitleCue> rawAsrCues = job.cues == null
                ? new ArrayList<>() : new ArrayList<>(job.cues);
            int rawCount = rawAsrCues.size();
            if (!job.isSrtOnly) job.cues = AsrPostFilter.clean(rawAsrCues, store.sourceLanguage);
            if (!job.isSrtOnly && rawCount > job.cues.size()) {
                updateJob(job, V2Store.STATE_TRANSCRIBING, 58,
                    "กรองข้อความที่อาจเป็นเสียงรบกวน " + (rawCount - job.cues.size()) + " บรรทัด (เหลือ " + job.cues.size() + " คิว)");
            }
            // Never discard every ASR segment silently: an aggressive post-filter can
            // mistake short real dialogue for hallucination. Keep the raw transcript for review.
            if (!job.isSrtOnly && rawCount > 0 && (job.cues == null || job.cues.isEmpty())) {
                job.cues = rawAsrCues;
                updateJob(job, V2Store.STATE_TRANSCRIBING, 58,
                    "⚠️ ตัวกรองเกินความเข้มงวด จึงเก็บผล ASR ดิบ " + rawCount + " บรรทัดไว้ให้ตรวจสอบ");
            }
            if (job.cues == null || job.cues.isEmpty()) {
                updateJob(job, V2Store.STATE_FAILED, 0,
                    "ASR ไม่คืนข้อความ (0 segments) — ยังยืนยันไม่ได้ว่าไฟล์ไม่มีเสียงพูด ลองเปลี่ยนโมเดล/ภาษา หรือเลือกแทร็กเสียงอื่น");
                return;
            }

            SrtAutoRepair.saveCheckpoint(this, job);
            if (!usedGeminiDirect && (store.autoTranslate || job.isSrtOnly)) {
                updateJob(job, V2Store.STATE_TRANSLATING, 60, "กำลังแปลเป็นภาษาไทย (2x Parallel)...");
                updateNotif("แปลภาษาไทย: " + job.displayName, 70);
                String provider = V2AiTranslator.translateAll(store, job.cues, store.sceneContext, cancelled, paused,
                    new V2AiTranslator.ProgressListener() {
                        @Override public void onBatch(int done, int tot, String pname) {
                            int pct = 60 + (int) ((done * 35.0) / Math.max(1, tot));
                            updateJob(job, V2Store.STATE_TRANSLATING, pct, "แปลแล้ว " + done + "/" + tot + " (" + pname + ")");
                            SrtAutoRepair.saveCheckpoint(V2PipelineService.this, job);
                        }
                        @Override public void onQuality(int checked, int repaired, int remainingIssues) {
                            job.qaCheckedCount = checked;
                            job.repairedCount = repaired;
                            job.remainingIssueCount = remainingIssues;
                            V2Store.get(V2PipelineService.this).saveJobsHistory(V2PipelineService.this);
                            postNotify();
                        }
                    });
                job.translatorUsed = provider;
            }

            if (cancelled.get()) {
                updateJob(job, V2Store.STATE_CANCELLED, 0, "ยกเลิกโดยผู้ใช้");
                return;
            }

            String base = job.displayName.replaceAll("\\.[^.]+$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
            String outName = store.defaultPrefix + base + ".srt";
            if (!job.isSrtOnly) SrtAutoRepair.repairCues(job.cues);
            String srt = V2Store.buildSubtitleText(job.cues, store.defaultExportType, "srt");
            String savedPath = V2Store.saveTextToDownloads(this, "SubX_SRT", outName, "application/x-subrip", srt);

            updateJob(job, V2Store.STATE_COMPLETED, 100, "เสร็จแล้ว · " + job.cues.size() + " บรรทัด · " + savedPath);
            SrtAutoRepair.clearCheckpoint(this, job);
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
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(this, uri, null);
            int trackIdx = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { trackIdx = i; format = f; break; }
            }
            if (trackIdx < 0 || format == null) throw new IllegalStateException("ไม่พบแทร็กเสียงในไฟล์");

            extractor.selectTrack(trackIdx);
            String mime = format.getString(MediaFormat.KEY_MIME);
            int srcRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) : 0L;

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            final int targetRate = 16000;
            final int chunkSamples = targetRate * 10; // ท่อนละ 10 วินาที
            float[] chunkBuf = new float[chunkSamples];
            int chunkFill = 0;
            long totalOutSamples = 0L;
            double resamplePos = 0.0;
            double step = (double) srcRate / (double) targetRate;
            float rmsGate = V2Store.get(this).rmsSilenceThreshold;

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;

            while (!outputDone && !cancelled.get()) {
                awaitIfPaused();
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int sz = extractor.readSampleData(inBuf, 0);
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long pts = extractor.getSampleTime();
                            codec.queueInputBuffer(inIdx, 0, sz, pts, 0);
                            extractor.advance();
                            if (durationUs > 0) {
                                int pct = 15 + (int) ((pts * 40L) / durationUs);
                                updateJob(job, V2Store.STATE_TRANSCRIBING, Math.min(55, pct),
                                    "SenseVoice Offline " + Math.min(99, (int) ((pts * 100L) / durationUs)) + "% (" + result.size() + " คิว)");
                            }
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 10_000);
                if (outIdx >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        byte[] raw = new byte[info.size];
                        outBuf.get(raw);
                        short[] pcm16 = new short[raw.length / 2];
                        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm16);

                        int frames = pcm16.length / Math.max(1, channels);
                        float[] mono = new float[frames];
                        for (int f = 0; f < frames; f++) {
                            float sum = 0f;
                            for (int ch = 0; ch < channels; ch++) sum += pcm16[f * channels + ch] / 32768f;
                            mono[f] = sum / channels;
                        }

                        while (resamplePos < frames) {
                            int idx = (int) resamplePos;
                            chunkBuf[chunkFill++] = mono[idx];
                            resamplePos += step;
                            if (chunkFill >= chunkSamples) {
                                long startMs = (totalOutSamples * 1000L) / targetRate;
                                long endMs = ((totalOutSamples + chunkFill) * 1000L) / targetRate;
                                totalOutSamples += chunkFill;
                                if (!AsrPostFilter.isSilentChunk(chunkBuf, targetRate, rmsGate)) {
                                    SubtitleCue oneCue = SenseVoiceBridge.transcribeChunk(this, chunkBuf, startMs, targetRate, 4, V2Store.get(this).sourceLanguage, null);
                                    if (oneCue != null) result.add(oneCue);
                                }
                                chunkFill = 0;
                            }
                        }
                        resamplePos -= frames;
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat nf = codec.getOutputFormat();
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        step = (double) srcRate / (double) targetRate;
                    }
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }

            if (chunkFill > targetRate / 4 && !cancelled.get()) {
                float[] tail = new float[chunkFill];
                System.arraycopy(chunkBuf, 0, tail, 0, chunkFill);
                long startMs = (totalOutSamples * 1000L) / targetRate;
                long endMs = ((totalOutSamples + chunkFill) * 1000L) / targetRate;
                if (!AsrPostFilter.isSilentChunk(tail, targetRate, rmsGate)) {
                    SubtitleCue oneCue = SenseVoiceBridge.transcribeChunk(this, tail, startMs, targetRate, 4, V2Store.get(this).sourceLanguage, null);
                    if (oneCue != null) result.add(oneCue);
                }
            }
            return result;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            try { extractor.release(); } catch (Exception ignored) {}
        }
    }

    private void awaitIfPaused() {
        while (paused.get() && !cancelled.get()) {
            try { Thread.sleep(250L); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cancelled.set(true);
                return;
            }
        }
    }

    private void updateJob(V2Store.JobItem job, String st, int pct, String detail) {
        String previousState = job.state;
        job.state = st; job.progress = pct; job.statusDetail = detail; job.updatedAt = System.currentTimeMillis();
        if (!st.equals(previousState) || pct == 0 || pct >= 100 || pct % 5 == 0) {
            V2Store.get(this).saveJobsHistory(this);
        }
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
            .setContentTitle("SubX Studio Pro v2.1")
            .setContentText(msg)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .build();
    }
}
