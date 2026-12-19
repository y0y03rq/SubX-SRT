package com.subx.studio.transcribe;

import java.util.Arrays;

/**
 * Streaming mono resampler (area-averaging / box filter) that KEEPS its phase between calls.
 *
 * Why: the old per-buffer resample() floored the output length of every decoder buffer
 * (e.g. 1024 samples @44.1 kHz -> 371.5 -> 371), so ~0.14 % of the audio was dropped every
 * buffer. Subtitle times are computed from the number of 16 kHz samples, so they drifted
 * EARLY by ~5 s after one hour of 44.1 kHz audio (~3.6 s for 48 kHz). Carrying the
 * fractional position across buffers makes the output length exact to +-1 sample.
 * Averaging also gives basic anti-aliasing when downsampling (44.1/48 kHz -> 16 kHz).
 */
public final class StreamResampler {
    private final double step;          // source samples per output sample
    private final boolean bypass;
    private float[] buf = new float[4096];
    private int len = 0;                // valid samples in buf
    private double pos = 0.0;           // next output position, relative to buf[0]

    public StreamResampler(int srcRate, int dstRate) {
        if (srcRate <= 0 || dstRate <= 0) throw new IllegalArgumentException("bad sample rate");
        this.step = (double) srcRate / dstRate;
        this.bypass = srcRate == dstRate;
    }

    /** Feed more source samples, get all output samples that are now complete. */
    public float[] push(float[] in) {
        if (in == null || in.length == 0) return new float[0];
        if (bypass) return in;

        if (len + in.length > buf.length) {
            buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + in.length));
        }
        System.arraycopy(in, 0, buf, len, in.length);
        len += in.length;

        int maxOut = (int) Math.max(0, Math.floor((len - pos) / step)) + 1;
        float[] out = new float[maxOut];
        int n = 0;
        while (true) {
            double end = pos + step;
            if (end > len) break;                       // need more input
            int i0 = (int) Math.floor(pos);
            int i1 = (int) Math.ceil(end);
            double acc = 0.0;
            for (int i = i0; i < i1; i++) {
                double lo = Math.max(i, pos);
                double hi = Math.min(i + 1, end);
                acc += buf[i] * (hi - lo);
            }
            if (n == out.length) out = Arrays.copyOf(out, n * 2 + 1);
            out[n++] = (float) (acc / step);
            pos = end;
        }

        // drop fully consumed source samples, keep the fractional phase
        int drop = (int) Math.floor(pos);
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, len - drop);
            len -= drop;
            pos -= drop;
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }
}
