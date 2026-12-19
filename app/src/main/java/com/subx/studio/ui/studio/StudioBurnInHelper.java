package com.subx.studio.ui.studio;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.subx.studio.service.SubXForegroundService;
import com.subx.studio.ui.StudioSessionStore;

public class StudioBurnInHelper {
    public static void promptAndStartBurnIn(Context ctx) {
        if (ctx == null) return;
        StudioSessionStore s = StudioSessionStore.get();
        if (s.selectedMediaUri == null) {
            Toast.makeText(ctx, "กรุณาเลือกไฟล์วิดีโอที่แท็บ Home ก่อนครับ", Toast.LENGTH_SHORT).show();
            return;
        }
        if (s.cues == null || s.cues.isEmpty()) {
            Toast.makeText(ctx, "ยังไม่มีซับสำหรับฝังลงวิดีโอ", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] modes = { "ฝังซับภาษาไทยอย่างเดียว (แนะนำ)", "ฝังซับคู่ (ต้นฉบับ + ไทย)" };
        new AlertDialog.Builder(ctx)
            .setTitle("🎬 ฝังซับลงวิดีโอ (Hardsub MP4)")
            .setItems(modes, (dialog, which) -> {
                Intent svc = new Intent(ctx, SubXForegroundService.class);
                svc.setAction(SubXForegroundService.ACTION_START_BURNIN);
                svc.putExtra("dual_sub", which == 1);
                ContextCompat.startForegroundService(ctx, svc);
                Toast.makeText(ctx, "เริ่มฝังซับลงวิดีโอเบื้องหลังแล้ว (ดูสถานะที่แถบแจ้งเตือน)", Toast.LENGTH_LONG).show();
            })
            .setNegativeButton("ยกเลิก", null)
            .show();
    }
}
