package com.subx.studio.ui.studio;

import android.content.Context;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.subx.studio.R;
import com.subx.studio.export.CentralizedExportEngine;
import com.subx.studio.export.SubtitleImporter;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.util.List;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.ui.StudioSessionStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class StudioProFragment extends Fragment {
    private VideoPreviewController videoController;
    private final ActivityResultLauncher<String[]> srtPicker = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null || getContext() == null) return;
            try {
                List<SubtitleCue> imported = SubtitleImporter.importFromUri(getContext(), uri);
                if (imported.isEmpty()) { Toast.makeText(getContext(), "ไม่พบข้อความซับในไฟล์นี้", Toast.LENGTH_SHORT).show(); return; }
                StudioSessionStore s = StudioSessionStore.get();
                s.pushUndoSnapshot(); s.cues.clear(); s.cues.addAll(imported); refreshList();
                Toast.makeText(getContext(), "นำเข้าซับสำเร็จ " + imported.size() + " บรรทัด", Toast.LENGTH_SHORT).show();
            } catch (Exception e) { Toast.makeText(getContext(), "อ่านไฟล์ SRT ไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        });

    private TextView tvCount;
    private CueAdapter adapter;
    private boolean onlyUntranslated = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_studio_pro, container, false);
        tvCount = v.findViewById(R.id.tv_studio_count);
        RecyclerView rv = v.findViewById(R.id.rv_cues);
        rv.setLayoutManager(new LinearLayoutManager(getContext()));
        adapter = new CueAdapter();
        rv.setAdapter(adapter);

        v.findViewById(R.id.btn_undo).setOnClickListener(x -> {
            if (StudioSessionStore.get().undo()) refreshList();
        });
        v.findViewById(R.id.btn_redo).setOnClickListener(x -> {
            if (StudioSessionStore.get().redo()) refreshList();
        });
        v.findViewById(R.id.filter_all).setOnClickListener(x -> { onlyUntranslated = false; refreshList(); });
        v.findViewById(R.id.filter_untranslated).setOnClickListener(x -> { onlyUntranslated = true; refreshList(); });
        v.findViewById(R.id.btn_add_sample).setOnClickListener(x -> {
            StudioSessionStore s = StudioSessionStore.get();
            s.pushUndoSnapshot();
            int nextId = s.cues.size() + 1;
            long start = (nextId - 1) * 3000L;
            s.cues.add(new SubtitleCue(nextId, start, start + 2500L, "Sample subtitle line #" + nextId, ""));
            refreshList();
        });
        
        v.findViewById(R.id.btn_shift_minus).setOnClickListener(x -> shiftAllCues(-500L));
        v.findViewById(R.id.btn_shift_plus).setOnClickListener(x -> shiftAllCues(500L));
                View btnImp = v.findViewById(R.id.btn_import_srt);
        if (btnImp != null) btnImp.setOnClickListener(x -> srtPicker.launch(new String[]{"*/*"}));
                View bBurn = v.findViewById(R.id.btn_burn_in_video);
        if (bBurn != null) bBurn.setOnClickListener(x -> StudioBurnInHelper.promptAndStartBurnIn(getContext()));
        v.findViewById(R.id.btn_studio_export).setOnClickListener(x -> exportFromStudio());

        refreshList();
        videoController = new VideoPreviewController(v, getContext());
        return v;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshList();
    }

    
    private void shiftAllCues(long deltaMs) {
        StudioSessionStore s = StudioSessionStore.get();
        if (s.cues.isEmpty()) return;
        s.pushUndoSnapshot();
        for (SubtitleCue c : s.cues) c.shift(deltaMs);
        refreshList();
        Toast.makeText(getContext(), "ขยับเวลาทั้งไฟล์ " + (deltaMs > 0 ? "+" : "") + deltaMs + " ms", Toast.LENGTH_SHORT).show();
    }

    private void refreshList() {
        List<SubtitleCue> all = StudioSessionStore.get().cues;
        List<SubtitleCue> filtered = new ArrayList<>();
        for (SubtitleCue c : all) {
            if (!onlyUntranslated || c.translatedText.trim().isEmpty()) filtered.add(c);
        }
        tvCount.setText("Studio Editor (" + filtered.size() + "/" + all.size() + " Cues)");
        adapter.setItems(filtered);
    }

    private void showEditBottomSheet(SubtitleCue cue) {
        Context ctx = getContext();
        if (ctx == null) return;
        BottomSheetDialog dialog = new BottomSheetDialog(ctx);
        View sheet = LayoutInflater.from(ctx).inflate(R.layout.sheet_edit_cue_pro, null);
        TextView tvTitle = sheet.findViewById(R.id.tv_sheet_title);
        TextView tvTime = sheet.findViewById(R.id.tv_sheet_time);
        EditText etOrig = sheet.findViewById(R.id.et_edit_original);
        EditText etThai = sheet.findViewById(R.id.et_edit_thai);

        tvTitle.setText("แก้ไข Cue #" + cue.cueId);
        tvTime.setText(fmt(cue.startMs) + " → " + fmt(cue.endMs));
        etOrig.setText(cue.originalText);
        etThai.setText(cue.translatedText);

        sheet.findViewById(R.id.btn_nudge_minus).setOnClickListener(v -> {
            StudioSessionStore.get().pushUndoSnapshot();
            cue.shift(-100);
            tvTime.setText(fmt(cue.startMs) + " → " + fmt(cue.endMs));
        });
        sheet.findViewById(R.id.btn_nudge_plus).setOnClickListener(v -> {
            StudioSessionStore.get().pushUndoSnapshot();
            cue.shift(100);
            tvTime.setText(fmt(cue.startMs) + " → " + fmt(cue.endMs));
        });
        sheet.findViewById(R.id.btn_save_cue).setOnClickListener(v -> {
            StudioSessionStore.get().pushUndoSnapshot();
            cue.originalText = etOrig.getText().toString();
            cue.translatedText = etThai.getText().toString();
            refreshList();
            dialog.dismiss();
        });

        dialog.setContentView(sheet);
        dialog.show();
    }

    private void exportFromStudio() {
        Context ctx = getContext();
        StudioSessionStore s = StudioSessionStore.get();
        if (ctx == null || s.cues.isEmpty()) {
            Toast.makeText(ctx, "ยังไม่มีซับสำหรับส่งออก", Toast.LENGTH_SHORT).show();
            return;
        }
        CentralizedExportEngine.ValidationReport rep = CentralizedExportEngine.validate(s.cues, CentralizedExportEngine.ContentMode.BOTH);
        if (!rep.isValid()) {
            Toast.makeText(ctx, rep.errors.get(0), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            File outRoot = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "SubX_Exports");
            String name = s.displayName.isEmpty() ? "SubX_Studio" : s.displayName;
            File out = CentralizedExportEngine.exportAllToFolder(outRoot, name, s.cues, true);
            Toast.makeText(ctx, "ส่งออกสำเร็จที่: " + out.getName(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(ctx, "ส่งออกไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String fmt(long ms) {
        long h = ms / 3600000, m = (ms % 3600000) / 60000, s = (ms % 60000) / 1000, r = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, r);
    }

    class CueAdapter extends RecyclerView.Adapter<CueAdapter.VH> {
        private List<SubtitleCue> items = new ArrayList<>();
        void setItems(List<SubtitleCue> list) { this.items = list; notifyDataSetChanged(); }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_cue_pro, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            SubtitleCue c = items.get(pos);
            h.tvId.setText("#" + c.cueId);
            h.tvTime.setText(fmt(c.startMs) + " → " + fmt(c.endMs));
            h.tvOrig.setText(c.originalText);
            boolean hasThai = !c.translatedText.trim().isEmpty();
            h.tvThai.setText(hasThai ? c.translatedText : "(แตะเพื่อเพิ่มคำแปลภาษาไทย)");
            h.tvStatus.setText(hasThai ? "แปลแล้ว" : "ยังไม่แปล");
            h.tvStatus.setBackgroundResource(hasThai ? R.drawable.bg_pro_pill_success : R.drawable.bg_pro_pill_warning);
            h.tvStatus.setTextColor(getResources().getColor(hasThai ? R.color.pro_success : R.color.pro_warning));
            h.itemView.setOnClickListener(v -> showEditBottomSheet(c));
        }

        @Override public int getItemCount() { return items.size(); }

        class VH extends RecyclerView.ViewHolder {
            TextView tvId, tvTime, tvStatus, tvOrig, tvThai;
            VH(View v) {
                super(v);
                tvId = v.findViewById(R.id.tv_cue_id);
                tvTime = v.findViewById(R.id.tv_cue_time);
                tvStatus = v.findViewById(R.id.tv_cue_status);
                tvOrig = v.findViewById(R.id.tv_cue_original);
                tvThai = v.findViewById(R.id.tv_cue_translated);
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (videoController != null) videoController.pause();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (videoController != null) videoController.release();
    }

}
