package com.subx.studio.ui.home;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.CheckBox;
import android.content.SharedPreferences;

import androidx.activity.result.ActivityResultLauncher;
import androidx.fragment.app.Fragment;

import com.subx.studio.R;
import com.subx.studio.core.BatchQueueManager;
import com.subx.studio.service.SubXForegroundService;

import java.util.List;

public class HomeBatchQueueHelper {

    public static void bind(Fragment fragment, View root, ActivityResultLauncher<String[]> multiPicker) {
        if (root == null || fragment.getContext() == null) return;
        Context ctx = fragment.getContext();
        TextView tvStatus = root.findViewById(R.id.tv_batch_queue_status);
        View btnAdd = root.findViewById(R.id.btn_batch_add_files);
        View btnStart = root.findViewById(R.id.btn_batch_start);
        View btnClear = root.findViewById(R.id.btn_batch_clear);

        updateStatus(tvStatus);
        CheckBox cbAutoTr = root.findViewById(R.id.cb_batch_auto_translate);
        if (cbAutoTr != null) {
            SharedPreferences prefs = ctx.getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
            cbAutoTr.setChecked(prefs.getBoolean("batch_auto_translate", true));
            cbAutoTr.setOnCheckedChangeListener((b, isChecked) ->
                prefs.edit().putBoolean("batch_auto_translate", isChecked).apply());
        }


        if (btnAdd != null && multiPicker != null) {
            btnAdd.setOnClickListener(v -> multiPicker.launch(new String[]{"video/*", "audio/*"}));
        }

        if (btnClear != null) {
            btnClear.setOnClickListener(v -> {
                BatchQueueManager.get().clearAll();
                updateStatus(tvStatus);
        CheckBox cbAutoTr = root.findViewById(R.id.cb_batch_auto_translate);
        if (cbAutoTr != null) {
            SharedPreferences prefs = ctx.getSharedPreferences("subx_pro_prefs", Context.MODE_PRIVATE);
            cbAutoTr.setChecked(prefs.getBoolean("batch_auto_translate", true));
            cbAutoTr.setOnCheckedChangeListener((b, isChecked) ->
                prefs.edit().putBoolean("batch_auto_translate", isChecked).apply());
        }

                Toast.makeText(ctx, "ล้างรายการคิวแล้ว", Toast.LENGTH_SHORT).show();
            });
        }

        if (btnStart != null) {
            btnStart.setOnClickListener(v -> {
                int pending = BatchQueueManager.get().pendingCount();
                if (pending == 0) {
                    Toast.makeText(ctx, "กรุณากด '➕ เพิ่มหลายไฟล์' เข้าคิวก่อนครับ", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent svc = new Intent(ctx, SubXForegroundService.class);
                svc.setAction(SubXForegroundService.ACTION_START_BATCH);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc);
                else ctx.startService(svc);
                Toast.makeText(ctx, "เริ่มประมวลผลคิว " + pending + " ไฟล์ต่อเนื่องเบื้องหลัง...", Toast.LENGTH_SHORT).show();
            });
        }
    }

    public static void onFilesPicked(Context ctx, List<Uri> uris, View root) {
        if (ctx == null || uris == null || uris.isEmpty()) return;
        int added = 0;
        for (Uri uri : uris) {
            try {
                ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String name = "media_" + (added + 1);
            long size = 0L;
            try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) name = c.getString(ni);
                    if (si >= 0) size = c.getLong(si);
                }
            } catch (Exception ignored) {}
            BatchQueueManager.get().enqueue(uri, name, size);
            added++;
        }
        if (root != null) {
            updateStatus(root.findViewById(R.id.tv_batch_queue_status));
        }
        Toast.makeText(ctx, "เพิ่มเข้าคิวแล้ว " + added + " ไฟล์", Toast.LENGTH_SHORT).show();
    }

    public static void updateStatus(TextView tvStatus) {
        if (tvStatus == null) return;
        List<BatchQueueManager.QueueEntry> list = BatchQueueManager.get().snapshot();
        if (list.isEmpty()) {
            tvStatus.setText("ยังไม่มีไฟล์ในคิว (เลือกได้หลายไฟล์พร้อมกัน)");
            return;
        }
        int pending = 0, done = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            BatchQueueManager.QueueEntry e = list.get(i);
            if ("PENDING".equals(e.status)) pending++;
            if ("DONE".equals(e.status)) done++;
            if (i < 3) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("• [").append(e.status).append("] ").append(e.displayName);
            }
        }
        if (list.size() > 3) sb.append("\n... และอีก ").append(list.size() - 3).append(" ไฟล์");
        tvStatus.setText("ทั้งหมด " + list.size() + " ไฟล์ (รอ " + pending + " • เสร็จ " + done + ")\n" + sb);
    }
}
