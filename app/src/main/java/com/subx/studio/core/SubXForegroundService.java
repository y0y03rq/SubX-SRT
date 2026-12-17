package com.subx.studio.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

public class SubXForegroundService extends Service {
    private static final String CH_ID = "subx_queue_channel";
    private static final int NOTIF_ID = 4091;
    private static final String EXTRA_TEXT = "text";
    private static final String EXTRA_PCT = "pct";
    private PowerManager.WakeLock wakeLock;

    public static void start(Context ctx, String text) {
        Intent i = new Intent(ctx, SubXForegroundService.class);
        i.putExtra(EXTRA_TEXT, text);
        i.putExtra(EXTRA_PCT, 0);
        try { ContextCompat.startForegroundService(ctx, i); } catch (Exception ignored) {}
    }

    public static void update(Context ctx, int pct, String text) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotif(ctx, pct, text));
        } catch (Exception ignored) {}
    }

    public static void stop(Context ctx) {
        try { ctx.stopService(new Intent(ctx, SubXForegroundService.class)); } catch (Exception ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel(this);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SubXStudio:QueueLock");
                wakeLock.acquire(2 * 60 * 60 * 1000L);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String text = intent != null && intent.hasExtra(EXTRA_TEXT) ? intent.getStringExtra(EXTRA_TEXT) : "กำลังประมวลผลคิวซับ...";
        int pct = intent != null ? intent.getIntExtra(EXTRA_PCT, 0) : 0;
        Notification n = buildNotif(this, pct, text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "SubX Background Queue", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private static Notification buildNotif(Context ctx, int pct, String text) {
        ensureChannel(ctx);
        return new NotificationCompat.Builder(ctx, CH_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("SubX Studio")
                .setContentText(text)
                .setProgress(100, Math.max(0, Math.min(100, pct)), pct <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }
}
