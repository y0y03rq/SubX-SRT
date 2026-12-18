package com.subx.studio.core;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.subx.studio.model.TaskItem;
import com.subx.studio.model.TaskStatus;

import java.util.ArrayList;
import java.util.List;

public class JobDatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "subx_studio_pro.db";
    private static final int DB_VERSION = 2;
    public static final String TABLE_TASKS = "tasks";
    public static final String TABLE_LOGS = "activity_logs";

    public JobDatabaseHelper(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_TASKS + " ("
            + "task_id TEXT PRIMARY KEY, content_fingerprint TEXT NOT NULL,"
            + "display_name TEXT NOT NULL, source_uri TEXT NOT NULL,"
            + "output_tree_uri TEXT, selected_audio_track INTEGER DEFAULT 0,"
            + "duration_ms INTEGER DEFAULT 0, file_size_bytes INTEGER DEFAULT 0,"
            + "status TEXT NOT NULL, progress_percent INTEGER DEFAULT 0,"
            + "current_stage TEXT, error_message TEXT, settings_snapshot_json TEXT,"
            + "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_fp ON " + TABLE_TASKS + "(content_fingerprint)");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_LOGS + " ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER NOT NULL,"
            + "task_id TEXT, file_name TEXT, stage TEXT NOT NULL,"
            + "severity TEXT NOT NULL, user_message TEXT NOT NULL, technical_details TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        onCreate(db);
    }

    public synchronized void upsertJob(TaskItem task) {
        ContentValues cv = new ContentValues();
        cv.put("task_id", task.taskId);
        cv.put("content_fingerprint", task.contentFingerprint);
        cv.put("display_name", task.displayName);
        cv.put("source_uri", task.sourceUri);
        cv.put("output_tree_uri", task.outputTreeUri);
        cv.put("selected_audio_track", task.selectedAudioTrack);
        cv.put("duration_ms", task.durationMs);
        cv.put("file_size_bytes", task.fileSizeBytes);
        cv.put("status", task.status.name());
        cv.put("progress_percent", task.progressPercent);
        cv.put("current_stage", task.currentStage);
        cv.put("error_message", task.errorMessage);
        cv.put("settings_snapshot_json", task.settingsSnapshotJson);
        cv.put("created_at", task.createdAt);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(TABLE_TASKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<TaskItem> getAllTasks() {
        List<TaskItem> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(TABLE_TASKS, null, null, null, null, null, "created_at DESC")) {
            while (c.moveToNext()) {
                TaskItem t = new TaskItem(
                    c.getString(c.getColumnIndexOrThrow("task_id")),
                    c.getString(c.getColumnIndexOrThrow("content_fingerprint")),
                    c.getString(c.getColumnIndexOrThrow("display_name")),
                    c.getString(c.getColumnIndexOrThrow("source_uri"))
                );
                t.outputTreeUri = c.getString(c.getColumnIndexOrThrow("output_tree_uri"));
                t.selectedAudioTrack = c.getInt(c.getColumnIndexOrThrow("selected_audio_track"));
                t.durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms"));
                t.fileSizeBytes = c.getLong(c.getColumnIndexOrThrow("file_size_bytes"));
                try { t.status = TaskStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))); }
                catch (Exception e) { t.status = TaskStatus.QUEUED; }
                t.progressPercent = c.getInt(c.getColumnIndexOrThrow("progress_percent"));
                t.currentStage = c.getString(c.getColumnIndexOrThrow("current_stage"));
                t.errorMessage = c.getString(c.getColumnIndexOrThrow("error_message"));
                t.settingsSnapshotJson = c.getString(c.getColumnIndexOrThrow("settings_snapshot_json"));
                t.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                t.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
                list.add(t);
            }
        }
        return list;
    }

    
    public synchronized void upsertJob(String name, String fp, String engineName, int progress, String status) {
        TaskItem t = new TaskItem(fp, fp, name, "");
        t.currentStage = engineName;
        t.progressPercent = progress;
        try { t.status = TaskStatus.valueOf("DONE".equals(status) ? "COMPLETED" : "ERROR".equals(status) ? "FAILED" : "ASR_RUNNING"); }
        catch (Exception e) { t.status = TaskStatus.QUEUED; }
        upsertJob(t);
    }

    public synchronized int getJobCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM " + TABLE_TASKS, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public synchronized void deleteTask(String taskId) {
        getWritableDatabase().delete(TABLE_TASKS, "task_id = ?", new String[]{taskId});
    }

    public synchronized void appendLog(String taskId, String fileName, String stage,
                                       String severity, String userMessage, String technicalDetails) {
        ContentValues cv = new ContentValues();
        cv.put("timestamp", System.currentTimeMillis());
        cv.put("task_id", taskId != null ? taskId : "");
        cv.put("file_name", fileName != null ? fileName : "");
        cv.put("stage", stage);
        cv.put("severity", severity);
        cv.put("user_message", redactSecrets(userMessage));
        cv.put("technical_details", redactSecrets(technicalDetails));
        getWritableDatabase().insert(TABLE_LOGS, null, cv);
    }

    public synchronized void clearLogs() {
        getWritableDatabase().delete(TABLE_LOGS, null, null);
    }

    private String redactSecrets(String input) {
        if (input == null) return "";
        return input
            .replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._\\-]+", "$1[REDACTED]")
            .replaceAll("(?i)(api[_-]?key[\"']?\\s*[:=]\\s*[\"']?)[A-Za-z0-9._\\-]+", "$1[REDACTED]")
            .replaceAll("sk-[A-Za-z0-9]{16,}", "[REDACTED_KEY]")
            .replaceAll("AIza[0-9A-Za-z\\-_]{30,}", "[REDACTED_KEY]");
    }
}
