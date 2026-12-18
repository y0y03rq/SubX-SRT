package com.subx.studio.transcribe;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class StreamingAudioDecoder {
    public static final int TARGET_SAMPLE_RATE = 16000;

    public interface PcmChunkConsumer {
        void onPcmChunk(float[] pcm16kMono, long chunkStartMs) throws Exception;
    }

    public static List<AudioTrackInfo> listAudioTracks(Context context, Uri uri) {
        List<AudioTrackInfo> tracks = new ArrayList<>();
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(context, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    String lang = f.containsKey(MediaFormat.KEY_LANGUAGE) ? f.getString(MediaFormat.KEY_LANGUAGE) : "und";
                    int sr = f.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? f.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
                    int ch = f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
                    tracks.add(new AudioTrackInfo(i, mime, lang, sr, ch));
                }
            }
        } catch (Exception ignored) {} finally { ex.release(); }
        return tracks;
    }

    public static void decodeTo16kMonoStream(Context context, Uri uri, int selectedTrackIndex, long startFromMs,
                                             AtomicBoolean cancelled, AsrBenchmarkMetrics metrics,
                                             PcmChunkConsumer consumer) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        long t0 = System.currentTimeMillis();
        try {
            ex.setDataSource(context, uri, null);
            int trackIdx = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    if (i == selectedTrackIndex || trackIdx == -1) trackIdx = i;
                }
            }
            if (trackIdx < 0) throw new IllegalStateException("ไม่พบ Audio Track");
            ex.selectTrack(trackIdx);
            MediaFormat fmt = ex.getTrackFormat(trackIdx);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int srcCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            if (metrics != null) {
                metrics.codec = mime; metrics.sampleRate = srcRate; metrics.channelCount = srcCh;
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) metrics.audioDurationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L;
            }
            if (startFromMs > 0) ex.seekTo(startFromMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            final int winSamples = TARGET_SAMPLE_RATE * 10;
            float[] winBuf = new float[winSamples];
            int winPos = 0;
            long winStartMs = startFromMs;

            while (!outDone && !cancelled.get()) {
                if (!inDone) {
                    int inIdx = codec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int sz = ex.readSampleData(inBuf, 0);
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10_000);
                if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        outBuf.order(ByteOrder.LITTLE_ENDIAN);
                        int frames = (info.size / 2) / Math.max(1, srcCh);
                        float[] mono = new float[frames];
                        for (int f = 0; f < frames; f++) {
                            float s = 0f;
                            for (int c = 0; c < srcCh; c++) s += outBuf.getShort() / 32768.0f;
                            mono[f] = s / srcCh;
                        }
                        float[] resampled = resample(mono, srcRate, TARGET_SAMPLE_RATE);
                        int off = 0;
                        while (off < resampled.length && !cancelled.get()) {
                            int cp = Math.min(winSamples - winPos, resampled.length - off);
                            System.arraycopy(resampled, off, winBuf, winPos, cp);
                            winPos += cp; off += cp;
                            if (winPos == winSamples) {
                                consumer.onPcmChunk(winBuf.clone(), winStartMs);
                                winStartMs += (winSamples * 1000L) / TARGET_SAMPLE_RATE;
                                winPos = 0;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
            if (winPos > 0 && !cancelled.get()) {
                float[] tail = new float[winPos];
                System.arraycopy(winBuf, 0, tail, 0, winPos);
                consumer.onPcmChunk(tail, winStartMs);
            }
        } finally {
            if (metrics != null) metrics.decodeTimeMs += (System.currentTimeMillis() - t0);
            if (codec != null) { try { codec.stop(); } catch (Exception ignored) {} try { codec.release(); } catch (Exception ignored) {} }
            ex.release();
        }
    }

    private static float[] resample(float[] in, int sr, int dr) {
        if (sr == dr || in.length == 0) return in;
        int outLen = (int) Math.max(1, ((long) in.length * dr) / sr);
        float[] out = new float[outLen];
        double ratio = (double) sr / dr;
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int idx = (int) pos;
            double frac = pos - idx;
            float s0 = in[Math.min(idx, in.length - 1)];
            float s1 = in[Math.min(idx + 1, in.length - 1)];
            out[i] = (float) (s0 + (s1 - s0) * frac);
        }
        return out;
    }
}
