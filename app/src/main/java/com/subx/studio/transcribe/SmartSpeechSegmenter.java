package com.subx.studio.transcribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * แบ่งเสียง 16kHz Mono PCM เฉพาะช่วงที่มีเสียงพูด (Adaptive RMS Energy VAD)
 * ตัดช่วงเงียบทิ้งก่อนส่งเข้า SenseVoice เพื่อให้ timestamp แม่นยำและลดอาการหลอน
 */
public class SmartSpeechSegmenter {
    public static final int SAMPLE_RATE = 16000;
    private static final int FRAME_MS = 30;
    private static final int FRAME_SAMPLES = (SAMPLE_RATE * FRAME_MS) / 1000; // 480 samples
    private static final float SPEECH_RMS_THRESHOLD = 0.012f;
    private static final int MIN_SPEECH_FRAMES = 10;   // ~300 ms
    private static final int MIN_SILENCE_FRAMES = 12;  // ~360 ms
    private static final int MAX_SEGMENT_FRAMES = 266; // ~8.0 s

    public static class SpeechSegment {
        public final float[] pcm;
        public final long startMs;
        public final long endMs;

        public SpeechSegment(float[] pcm, long startMs, long endMs) {
            this.pcm = pcm;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    public static List<SpeechSegment> segment(float[] pcm16k, long chunkOffsetMs) {
        List<SpeechSegment> out = new ArrayList<>();
        if (pcm16k == null || pcm16k.length < FRAME_SAMPLES) return out;

        int totalFrames = pcm16k.length / FRAME_SAMPLES;
        boolean inSpeech = false;
        int segStartFrame = 0;
        int silenceCount = 0;

        for (int f = 0; f < totalFrames; f++) {
            float rms = computeRms(pcm16k, f * FRAME_SAMPLES, FRAME_SAMPLES);
            boolean isVoice = rms >= SPEECH_RMS_THRESHOLD;

            if (!inSpeech) {
                if (isVoice) {
                    inSpeech = true;
                    segStartFrame = Math.max(0, f - 2); // padding ด้านหน้า 60ms
                    silenceCount = 0;
                }
            } else {
                int segLenFrames = f - segStartFrame;
                if (!isVoice) {
                    silenceCount++;
                    if (silenceCount >= MIN_SILENCE_FRAMES || segLenFrames >= MAX_SEGMENT_FRAMES) {
                        int segEndFrame = Math.min(totalFrames, f - silenceCount + 3);
                        addIfValid(out, pcm16k, chunkOffsetMs, segStartFrame, segEndFrame);
                        inSpeech = false;
                        silenceCount = 0;
                    }
                } else {
                    silenceCount = 0;
                    if (segLenFrames >= MAX_SEGMENT_FRAMES) {
                        addIfValid(out, pcm16k, chunkOffsetMs, segStartFrame, f);
                        segStartFrame = f;
                    }
                }
            }
        }

        if (inSpeech) {
            addIfValid(out, pcm16k, chunkOffsetMs, segStartFrame, totalFrames);
        }
        return out;
    }

    private static void addIfValid(List<SpeechSegment> out, float[] pcm, long offsetMs, int startF, int endF) {
        if (endF - startF < MIN_SPEECH_FRAMES) return;
        int sIdx = Math.max(0, startF * FRAME_SAMPLES);
        int eIdx = Math.min(pcm.length, endF * FRAME_SAMPLES);
        if (eIdx <= sIdx) return;
        float[] slice = Arrays.copyOfRange(pcm, sIdx, eIdx);
        long startMs = offsetMs + (sIdx * 1000L) / SAMPLE_RATE;
        long endMs = offsetMs + (eIdx * 1000L) / SAMPLE_RATE;
        out.add(new SpeechSegment(slice, startMs, endMs));
    }

    private static float computeRms(float[] buf, int offset, int len) {
        double sum = 0.0;
        int end = Math.min(buf.length, offset + len);
        for (int i = offset; i < end; i++) {
            double v = buf[i];
            sum += v * v;
        }
        return (float) Math.sqrt(sum / Math.max(1, end - offset));
    }
}
