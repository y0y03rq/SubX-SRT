package com.subx.studio.ui.history;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.subx.studio.R;
import com.subx.studio.core.JobDatabaseHelper;
import com.subx.studio.model.TaskItem;
import com.subx.studio.model.TaskStatus;

import java.util.ArrayList;
import java.util.List;

public class HistoryProFragment extends Fragment {
    private TaskAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_history_pro, container, false);
        RecyclerView rv = v.findViewById(R.id.rv_history);
        rv.setLayoutManager(new LinearLayoutManager(getContext()));
        adapter = new TaskAdapter();
        rv.setAdapter(adapter);

        v.findViewById(R.id.btn_refresh_history).setOnClickListener(x -> loadTasks());
        v.findViewById(R.id.btn_clear_logs).setOnClickListener(x -> {
            if (getContext() != null) {
                new JobDatabaseHelper(getContext()).clearLogs();
                Toast.makeText(getContext(), "ล้าง Activity Logs เรียบร้อย", Toast.LENGTH_SHORT).show();
            }
        });

        loadTasks();
        return v;
    }

    @Override
    public void onResume() {
        super.onResume();
        loadTasks();
    }

    private void loadTasks() {
        if (getContext() == null) return;
        List<TaskItem> tasks = new JobDatabaseHelper(getContext()).getAllTasks();
        adapter.setItems(tasks);
    }

    class TaskAdapter extends RecyclerView.Adapter<TaskAdapter.VH> {
        private List<TaskItem> items = new ArrayList<>();
        void setItems(List<TaskItem> list) { this.items = list; notifyDataSetChanged(); }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_cue_pro, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            TaskItem t = items.get(pos);
            h.tvId.setText(t.progressPercent + "%");
            h.tvTime.setText("Track #" + t.selectedAudioTrack + " • " + (t.currentStage != null ? t.currentStage : ""));
            h.tvOrig.setText(t.displayName);
            h.tvThai.setText(t.errorMessage != null && !t.errorMessage.isEmpty() ? t.errorMessage : "Fingerprint: " + t.contentFingerprint);
            h.tvStatus.setText(t.status.name());
            if (t.status == TaskStatus.COMPLETED) {
                h.tvStatus.setBackgroundResource(R.drawable.bg_pro_pill_success);
                h.tvStatus.setTextColor(getResources().getColor(R.color.pro_success));
            } else if (t.status == TaskStatus.FAILED || t.status == TaskStatus.CANCELLED) {
                h.tvStatus.setBackgroundResource(R.drawable.bg_pro_pill_error);
                h.tvStatus.setTextColor(getResources().getColor(R.color.pro_error));
            } else {
                h.tvStatus.setBackgroundResource(R.drawable.bg_pro_pill_warning);
                h.tvStatus.setTextColor(getResources().getColor(R.color.pro_warning));
            }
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
}
