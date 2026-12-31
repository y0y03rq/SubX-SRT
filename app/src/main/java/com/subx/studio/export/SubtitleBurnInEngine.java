package com.subx.studio.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Surface;

import com.subx.studio.model.SubtitleCue;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * เอนจินฝังซับลงวิดีโอ (Burn-in / Hardsub) ด้วย Hardware MediaCodec + OpenGL ES 2.0
 * คัดลอกแทร็กเสียงเดิมแบบ Lossless และเซฟลง Downloads/SubX_Video/ โดยตรง
 */
public class SubtitleBurnInEngine {

    public interface ProgressCallback {
        void onProgress(int percent, String detail);
    }

    public static String burnInToDownloads(
            Context context,
            Uri inputVideoUri,
            String displayName,
            List<SubtitleCue> cues,
            boolean dualSub,
            AtomicBoolean cancelled,
            ProgressCallback cb
    ) throws Exception {
        File tempOut = new File(context.getCacheDir(), "subx_hardsub_" + System.currentTimeMillis() + ".mp4");
        try {
            transcodeWithSubtitles(context, inputVideoUri, tempOut, cues, dualSub, cancelled, cb);
            if (cancelled.get()) {
                throw new IllegalStateException("ยกเลิกการฝังซับแล้ว");
            }
            if (cb != null) cb.onProgress(98, "กำลังบันทึกวิดีโอลง Downloads/SubX_Video/...");
            return saveMp4ToDownloads(context, displayName, tempOut);
        } finally {
            if (tempOut.exists()) tempOut.delete();
        }
    }

    private static String saveMp4ToDownloads(Context context, String rawName, File srcMp4) throws Exception {
        String base = (rawName == null || rawName.trim().isEmpty()) ? "subx_video" : rawName.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "subx_video";
        String outName = base + "_hardsub.mp4";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = context.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, outName);
            cv.put(MediaStore.Downloads.MIME_TYPE, "video/mp4");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SubX_Video");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IllegalStateException("ไม่สามารถสร้างไฟล์วิดีโอใน Downloads ได้");

            try (FileInputStream fis = new FileInputStream(srcMp4); OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new IllegalStateException("เปิดสตรีมเขียน MP4 ไม่ได้");
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) > 0) os.write(buf, 0, n);
                os.flush();
            } finally {
                cv.clear();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(uri, cv, null, null);
            }
            return "Downloads/SubX_Video/" + outName;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SubX_Video");
            if (!dir.exists()) dir.mkdirs();
            File dest = new File(dir, outName);
            try (FileInputStream fis = new FileInputStream(srcMp4); FileOutputStream fos = new FileOutputStream(dest)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) > 0) fos.write(buf, 0, n);
                fos.flush();
            }
            return dest.getAbsolutePath();
        }
    }

    private static void transcodeWithSubtitles(
            Context context,
            Uri inputUri,
            File outputMp4,
            List<SubtitleCue> cues,
            boolean dualSub,
            AtomicBoolean cancelled,
            ProgressCallback cb
    ) throws Exception {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        GlBurnRenderer gl = null;

        try {
            videoExtractor.setDataSource(context, inputUri, null);
            int videoTrack = selectTrack(videoExtractor, "video/");
            if (videoTrack < 0) throw new IllegalStateException("ไม่พบแทร็กวิดีโอในไฟล์นี้");
            videoExtractor.selectTrack(videoTrack);
            MediaFormat inVideoFmt = videoExtractor.getTrackFormat(videoTrack);

            int width = inVideoFmt.getInteger(MediaFormat.KEY_WIDTH);
            int height = inVideoFmt.getInteger(MediaFormat.KEY_HEIGHT);
            int rotation = inVideoFmt.containsKey(MediaFormat.KEY_ROTATION) ? inVideoFmt.getInteger(MediaFormat.KEY_ROTATION) : 0;
            long durationUs = inVideoFmt.containsKey(MediaFormat.KEY_DURATION) ? inVideoFmt.getLong(MediaFormat.KEY_DURATION) : 0L;
            int fps = inVideoFmt.containsKey(MediaFormat.KEY_FRAME_RATE) ? inVideoFmt.getInteger(MediaFormat.KEY_FRAME_RATE) : 30;

            int outW = (width % 2 == 0) ? width : width - 1;
            int outH = (height % 2 == 0) ? height : height - 1;
            int bitrate = Math.min(8_000_000, Math.max(2_000_000, outW * outH * 4));

            MediaFormat encFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH);
            encFmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            encFmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            encFmt.setInteger(MediaFormat.KEY_FRAME_RATE, Math.max(15, Math.min(60, fps)));
            encFmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface encSurface = encoder.createInputSurface();
            encoder.start();

            gl = new GlBurnRenderer(encSurface, outW, outH);
            Surface decSurface = gl.getDecoderSurface();

            String mime = inVideoFmt.getString(MediaFormat.KEY_MIME);
            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(inVideoFmt, decSurface, null, 0);
            decoder.start();

            muxer = new MediaMuxer(outputMp4.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (rotation != 0) muxer.setOrientationHint(rotation);

            int audioTrack = -1;
            int muxAudioTrack = -1;
            MediaFormat inAudioFmt = null;
            try {
                audioExtractor.setDataSource(context, inputUri, null);
                audioTrack = selectTrack(audioExtractor, "audio/");
                if (audioTrack >= 0) {
                    audioExtractor.selectTrack(audioTrack);
                    inAudioFmt = audioExtractor.getTrackFormat(audioTrack);
                }
            } catch (Exception ignored) { audioTrack = -1; }

            MediaCodec.BufferInfo decInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo encInfo = new MediaCodec.BufferInfo();
            int muxVideoTrack = -1;
            boolean muxerStarted = false;
            boolean inputDone = false, decoderDone = false, encoderDone = false;
            int lastPct = -1;

            while (!encoderDone && !cancelled.get()) {
                if (!inputDone) {
                    int inIdx = decoder.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer buf = decoder.getInputBuffer(inIdx);
                        int size = videoExtractor.readSampleData(buf, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, videoExtractor.getSampleTime(), 0);
                            videoExtractor.advance();
                        }
                    }
                }

                if (!decoderDone) {
                    int outIdx = decoder.dequeueOutputBuffer(decInfo, 10_000);
                    if (outIdx >= 0) {
                        boolean doRender = decInfo.size != 0;
                        boolean eos = (decInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        decoder.releaseOutputBuffer(outIdx, doRender);
                        if (doRender) {
                            gl.awaitNewImage();
                            long ptsMs = decInfo.presentationTimeUs / 1000L;
                            String subText = findSubtitleAt(cues, ptsMs, dualSub);
                            gl.drawFrameWithSubtitle(subText, decInfo.presentationTimeUs * 1000L);
                            if (durationUs > 0 && cb != null) {
                                int pct = (int) Math.min(95, (decInfo.presentationTimeUs * 95L) / durationUs);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    cb.onProgress(pct, "กำลังฝังซับลงวิดีโอ " + pct + "%");
                                }
                            }
                        }
                        if (eos) {
                            decoderDone = true;
                            encoder.signalEndOfInputStream();
                        }
                    }
                }

                int encIdx = encoder.dequeueOutputBuffer(encInfo, 10_000);
                if (encIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        muxVideoTrack = muxer.addTrack(encoder.getOutputFormat());
                        if (inAudioFmt != null) muxAudioTrack = muxer.addTrack(inAudioFmt);
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (encIdx >= 0) {
                    ByteBuffer encoded = encoder.getOutputBuffer(encIdx);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) encInfo.size = 0;
                    if (encInfo.size != 0 && muxerStarted) {
                        encoded.position(encInfo.offset);
                        encoded.limit(encInfo.offset + encInfo.size);
                        muxer.writeSampleData(muxVideoTrack, encoded, encInfo);
                    }
                    encoder.releaseOutputBuffer(encIdx, false);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) encoderDone = true;
                }
            }

            if (!cancelled.get() && muxerStarted && muxAudioTrack >= 0) {
                if (cb != null) cb.onProgress(96, "กำลังรวมแทร็กเสียงเดิมเข้าวิดีโอ...");
                ByteBuffer audioBuf = ByteBuffer.allocate(256 * 1024);
                MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();
                while (!cancelled.get()) {
                    int sz = audioExtractor.readSampleData(audioBuf, 0);
                    if (sz < 0) break;
                    aInfo.offset = 0;
                    aInfo.size = sz;
                    aInfo.presentationTimeUs = audioExtractor.getSampleTime();
                    int sampleFlags = audioExtractor.getSampleFlags();
                    aInfo.flags = 0;
                    if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        aInfo.flags |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
                    }
                    if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        aInfo.flags |= MediaCodec.BUFFER_FLAG_PARTIAL_FRAME;
                    }
                    muxer.writeSampleData(muxAudioTrack, audioBuf, aInfo);
                    audioExtractor.advance();
                }
            }
        } finally {
            try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Exception ignored) {}
            try { if (encoder != null) { encoder.stop(); encoder.release(); } } catch (Exception ignored) {}
            try { if (gl != null) gl.release(); } catch (Exception ignored) {}
            try { if (muxer != null) { muxer.stop(); muxer.release(); } } catch (Exception ignored) {}
            try { videoExtractor.release(); } catch (Exception ignored) {}
            try { audioExtractor.release(); } catch (Exception ignored) {}
        }
    }

    private static int selectTrack(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith(prefix)) return i;
        }
        return -1;
    }

    private static String findSubtitleAt(List<SubtitleCue> cues, long ms, boolean dual) {
        if (cues == null) return "";
        for (SubtitleCue c : cues) {
            if (ms >= c.startMs && ms <= c.endMs) {
                String orig = c.originalText != null ? c.originalText.trim() : "";
                String tr = c.translatedText != null ? c.translatedText.trim() : "";
                if (dual && !orig.isEmpty() && !tr.isEmpty()) return orig + "\n" + tr;
                return !tr.isEmpty() ? tr : orig;
            }
        }
        return "";
    }

    private static class GlBurnRenderer implements SurfaceTexture.OnFrameAvailableListener {
        private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
        private final int width, height;
        private int videoProgram, overlayProgram;
        private int videoTexId, overlayTexId;
        private SurfaceTexture surfaceTexture;
        private Surface decoderSurface;
        private final Object frameSync = new Object();
        private boolean frameAvailable = false;
        private final float[] stMatrix = new float[16];
        private final FloatBuffer quadBuf;
        private String lastSubText = null;
        private boolean hasOverlay = false;

        private static final float[] QUAD = {
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f
        };

        private static final String VS_VIDEO =
            "uniform mat4 uSTMatrix;\n" +
            "attribute vec4 aPos;\n" +
            "attribute vec4 aTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() { gl_Position = aPos; vTex = (uSTMatrix * aTex).xy; }\n";

        private static final String FS_VIDEO =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform samplerExternalOES sTex;\n" +
            "void main() { gl_FragColor = texture2D(sTex, vTex); }\n";

        private static final String VS_OVERLAY =
            "attribute vec4 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() { gl_Position = aPos; vTex = vec2(aTex.x, 1.0 - aTex.y); }\n";

        private static final String FS_OVERLAY =
            "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform sampler2D sTex;\n" +
            "void main() { gl_FragColor = texture2D(sTex, vTex); }\n";

        GlBurnRenderer(Surface encoderSurface, int w, int h) {
            this.width = w; this.height = h;
            quadBuf = ByteBuffer.allocateDirect(QUAD.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            quadBuf.put(QUAD).position(0);
            initEgl(encoderSurface);
            initGl();
        }

        private void initEgl(Surface surface) {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] ver = new int[2];
            EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1);
            int[] cfgAttrs = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142, 1,
                EGL14.EGL_NONE
            };
            EGLConfig[] cfgs = new EGLConfig[1];
            int[] num = new int[1];
            EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, cfgs, 0, 1, num, 0);
            int[] ctxAttrs = { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE };
            eglContext = EGL14.eglCreateContext(eglDisplay, cfgs[0], EGL14.EGL_NO_CONTEXT, ctxAttrs, 0);
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfgs[0], surface, new int[]{EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);
        }

        private void initGl() {
            videoProgram = createProgram(VS_VIDEO, FS_VIDEO);
            overlayProgram = createProgram(VS_OVERLAY, FS_OVERLAY);
            int[] tex = new int[2];
            GLES20.glGenTextures(2, tex, 0);
            videoTexId = tex[0];
            overlayTexId = tex[1];

            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

            surfaceTexture = new SurfaceTexture(videoTexId);
            surfaceTexture.setOnFrameAvailableListener(this);
            decoderSurface = new Surface(surfaceTexture);
        }

        Surface getDecoderSurface() { return decoderSurface; }

        @Override
        public void onFrameAvailable(SurfaceTexture st) {
            synchronized (frameSync) { frameAvailable = true; frameSync.notifyAll(); }
        }

        void awaitNewImage() {
            synchronized (frameSync) {
                while (!frameAvailable) {
                    try { frameSync.wait(2500); if (!frameAvailable) break; } catch (InterruptedException ignored) {}
                }
                frameAvailable = false;
            }
            surfaceTexture.updateTexImage();
            surfaceTexture.getTransformMatrix(stMatrix);
        }

        void drawFrameWithSubtitle(String subText, long ptsNanos) {
            GLES20.glViewport(0, 0, width, height);
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glUseProgram(videoProgram);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(videoProgram, "uSTMatrix"), 1, false, stMatrix, 0);
            drawQuad(videoProgram);

            if (!subText.equals(lastSubText)) {
                lastSubText = subText;
                hasOverlay = !subText.isEmpty();
                if (hasOverlay) uploadSubtitleTexture(subText);
            }
            if (hasOverlay) {
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glUseProgram(overlayProgram);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId);
                drawQuad(overlayProgram);
            }

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNanos);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
        }

        private void uploadSubtitleTexture(String text) {
            Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            canvas.drawColor(Color.TRANSPARENT);

            float textSize = Math.max(24f, Math.min(54f, height * 0.045f));
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.WHITE);
            tp.setTextSize(textSize);
            tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            tp.setShadowLayer(4f, 0f, 2f, Color.BLACK);

            int maxTextW = (int) (width * 0.86f);
            StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), tp, maxTextW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(6f, 1.0f).build();

            float maxLineW = 0f;
            for (int i = 0; i < layout.getLineCount(); i++) maxLineW = Math.max(maxLineW, layout.getLineWidth(i));

            float padX = 24f, padY = 14f;
            float boxW = Math.min(width * 0.92f, maxLineW + padX * 2);
            float boxH = layout.getHeight() + padY * 2;
            float left = (width - boxW) / 2f;
            float bottom = height - Math.max(28f, height * 0.06f);
            float top = bottom - boxH;

            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(Color.argb(175, 10, 14, 20));
            canvas.drawRoundRect(new RectF(left, top, left + boxW, bottom), 16f, 16f, bg);

            canvas.save();
            canvas.translate((width - maxTextW) / 2f, top + padY);
            layout.draw(canvas);
            canvas.restore();

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
            bmp.recycle();
        }

        private void drawQuad(int prog) {
            int posLoc = GLES20.glGetAttribLocation(prog, "aPos");
            int texLoc = GLES20.glGetAttribLocation(prog, "aTex");
            quadBuf.position(0);
            GLES20.glEnableVertexAttribArray(posLoc);
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuf);
            quadBuf.position(2);
            GLES20.glEnableVertexAttribArray(texLoc);
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        private static int createProgram(String vs, String fs) {
            int v = loadShader(GLES20.GL_VERTEX_SHADER, vs);
            int f = loadShader(GLES20.GL_FRAGMENT_SHADER, fs);
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, v); GLES20.glAttachShader(p, f);
            GLES20.glLinkProgram(p);
            return p;
        }

        private static int loadShader(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            return s;
        }

        void release() {
            if (decoderSurface != null) decoderSurface.release();
            if (surfaceTexture != null) surfaceTexture.release();
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
                EGL14.eglTerminate(eglDisplay);
            }
        }
    }
}
