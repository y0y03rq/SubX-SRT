package com.subx.studio.core;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public class JobDatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "subx_studio.sqlite";
    private static final int DB_VERSION = 1;

    public JobDatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS jobs (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "file_name TEXT NOT NULL," +
                "video_fingerprint TEXT," +
                "engine TEXT," +
                "checkpoint_index INTEGER DEFAULT 0," +
                "status TEXT," +
                "updated_at INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS jobs");
        onCreate(db);
    }

    public long upsertJob(String fileName, String fingerprint, String engine, int checkpoint, String status) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("file_name", fileName);
        cv.put("video_fingerprint", fingerprint);
        cv.put("engine", engine);
        cv.put("checkpoint_index", checkpoint);
        cv.put("status", status);
        cv.put("updated_at", System.currentTimeMillis());
        return db.insert("jobs", null, cv);
    }

    public int getJobCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM jobs", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }
}
