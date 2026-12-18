package com.subx.studio.ui.studio;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import com.subx.studio.R;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.ui.StudioSessionStore;

import java.util.List;
import java.util.Locale;

public class VideoPreviewController {
    private final VideoView videoView;
    private final TextView tvEmpty;
    private final TextView tvSubOverlay;
    private final TextView btnPlayPause;
    private final TextView btnToggle;
    private final View bodyContainer;
    private final SeekBar seekBar;
    private final TextView tvTime;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Uri loadedUri = null;
    private int durationMs = 0;
    private boolean userSeeking = false;
    private boolean prepared = false;
    private boolean dualMode = false;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (videoView != null && prepared) {
                try {
                    int pos = videoView.getCurrentPosition();
                    if (!userSeeking) seekBar.setProgress(pos);
                    updateTimeAndSubtitle(pos);
                    if (videoView.isPlaying()) {
                        btnPlayPause.setText("⏸ พัก");
                        handler.postDelayed(this, 100);
                    } else {
                        btnPlayPause.setText("▶ เล่น");
                    }
                } catch (Exception ignored) {}
            }
        }
    };

    public VideoPreviewController(View root, Context context) {
        videoView = root.findViewById(R.id.studio_video_view);
        tvEmpty = root.findViewById(R.id.tv_video_empty);
        tvSubOverlay = root.findViewById(R.id.tv_video_sub_overlay);
        btnPlayPause = root.findViewById(R.id.btn_vid_play_pause);
        btnToggle = root.findViewById(R.id.btn_toggle_video);
        bodyContainer = root.findViewById(R.id.video_preview_body);
        seekBar = root.findViewById(R.id.seek_vid);
        tvTime = root.findViewById(R.id.tv_vid_time);

        if (videoView == null) return;
        TextView btnDual = root.findViewById(R.id.btn_dual_sub_toggle);
        if (btnDual != null) {
            btnDual.setOnClickListener(v -> {
                dualMode = !dualMode;
                btnDual.setText(dualMode ? "ซับ: คู่" : "ซับ: ไทย");
                if (prepared) updateTimeAndSubtitle(videoView.getCurrentPosition());
            });
        }


        btnToggle.setOnClickListener(v -> {
            if (bodyContainer.getVisibility() == View.VISIBLE) {
                bodyContainer.setVisibility(View.GONE);
                btnToggle.setText("แสดง");
                pause();
            } else {
                bodyContainer.setVisibility(View.VISIBLE);
                btnToggle.setText("ซ่อน");
            }
        });

        btnPlayPause.setOnClickListener(v -> {
            if (!prepared) {
                syncMediaFromSession();
                return;
            }
            if (videoView.isPlaying()) {
                pause();
            } else {
                videoView.start();
                btnPlayPause.setText("⏸ พัก");
                handler.removeCallbacks(ticker);
                handler.post(ticker);
            }
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) updateTimeAndSubtitle(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (prepared) videoView.seekTo(sb.getProgress());
            }
        });

        videoView.setOnPreparedListener(mp -> {
            prepared = true;
            durationMs = Math.max(1, mp.getDuration());
            seekBar.setMax(durationMs);
            tvEmpty.setVisibility(View.GONE);
            updateTimeAndSubtitle(videoView.getCurrentPosition());
        });

        videoView.setOnCompletionListener(mp -> {
            btnPlayPause.setText("▶ เล่น");
            handler.removeCallbacks(ticker);
        });

        videoView.setOnErrorListener((mp, what, extra) -> {
            prepared = false;
            tvEmpty.setVisibility(View.VISIBLE);
            tvEmpty.setText("ไม่รองรับพรีวิวไฟล์นี้ (ยังแก้ไขซับได้ปกติ)");
            return true;
        });

        syncMediaFromSession();
    }

    public void syncMediaFromSession() {
        if (videoView == null) return;
        TextView btnDual = root.findViewById(R.id.btn_dual_sub_toggle);
        if (btnDual != null) {
            btnDual.setOnClickListener(v -> {
                dualMode = !dualMode;
                btnDual.setText(dualMode ? "ซับ: คู่" : "ซับ: ไทย");
                if (prepared) updateTimeAndSubtitle(videoView.getCurrentPosition());
            });
        }

        Uri uri = StudioSessionStore.get().selectedMediaUri;
        if (uri == null) {
            tvEmpty.setVisibility(View.VISIBLE);
            tvEmpty.setText("เลือกไฟล์วิดีโอที่แท็บ Home เพื่อพรีวิวซับ");
            return;
        }
        if (uri.equals(loadedUri) && prepared) return;
        loadedUri = uri;
        prepared = false;
        tvEmpty.setVisibility(View.VISIBLE);
        tvEmpty.setText("กำลังโหลดวิดีโอ...");
        try {
            videoView.setVideoURI(uri);
            videoView.seekTo(1);
        } catch (Exception e) {
            tvEmpty.setText("โหลดวิดีโอไม่สำเร็จ");
        }
    }

    public void seekToMs(long ms) {
        if (videoView == null || !prepared) return;
        int target = (int) Math.max(0, Math.min(durationMs, ms));
        videoView.seekTo(target);
        seekBar.setProgress(target);
        updateTimeAndSubtitle(target);
    }

    public void pause() {
        handler.removeCallbacks(ticker);
        if (videoView != null && prepared && videoView.isPlaying()) {
            videoView.pause();
        }
        if (btnPlayPause != null) btnPlayPause.setText("▶ เล่น");
    }

    public void release() {
        handler.removeCallbacks(ticker);
        if (videoView != null) {
            try { videoView.stopPlayback(); } catch (Exception ignored) {}
        }
    }

    private void updateTimeAndSubtitle(int posMs) {
        tvTime.setText(fmt(posMs) + " / " + fmt(durationMs));
        List<SubtitleCue> cues = StudioSessionStore.get().cues;
        String activeText = "";
        if (cues != null) {
            for (SubtitleCue c : cues) {
                if (posMs >= c.startMs && posMs <= c.endMs) {
                    boolean hasTr = c.translatedText != null && !c.translatedText.trim().isEmpty();
                    String orig = c.originalText != null ? c.originalText.trim() : "";
                    String tr = hasTr ? c.translatedText.trim() : "";
                    if (dualMode && !orig.isEmpty() && !tr.isEmpty()) activeText = orig + "\n" + tr;
                    else activeText = !tr.isEmpty() ? tr : orig;
                    break;
                }
            }
        }
        if (activeText.isEmpty()) {
            tvSubOverlay.setVisibility(View.GONE);
        } else {
            tvSubOverlay.setText(activeText);
            tvSubOverlay.setVisibility(View.VISIBLE);
        }
    }

    private static String fmt(int ms) {
        int sec = Math.max(0, ms / 1000);
        int m = sec / 60;
        int s = sec % 60;
        return String.format(Locale.US, "%02d:%02d", m, s);
    }
}
