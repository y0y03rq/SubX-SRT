package com.subx.studio.ui;

import android.net.Uri;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.AudioTrackInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Stack;
import java.util.concurrent.CopyOnWriteArrayList;

public class StudioSessionStore {
    private static final StudioSessionStore INSTANCE = new StudioSessionStore();
    public static StudioSessionStore get() { return INSTANCE; }

    public Uri selectedMediaUri;
    public String displayName = "";
    public long fileSizeBytes = 0L;
    public List<AudioTrackInfo> tracks = new ArrayList<>();
    public int selectedTrackIndex = 0;

    // CopyOnWriteArrayList: the foreground service mutates this list while the UI iterates it
    public final List<SubtitleCue> cues = new CopyOnWriteArrayList<>();
    private final Stack<List<SubtitleCue>> undoStack = new Stack<>();
    private final Stack<List<SubtitleCue>> redoStack = new Stack<>();

    public String activeStage = "IDLE"; // IDLE, DECODE, ASR, TRANSLATE, EXPORT, DONE
    public int progressPercent = 0;
    public String statusDetail = "พร้อมทำงาน — เลือกไฟล์สื่อเพื่อเริ่มต้น";

    public synchronized void pushUndoSnapshot() {
        undoStack.push(cloneCues(cues));
        redoStack.clear();
    }

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }

    public synchronized boolean undo() {
        if (undoStack.isEmpty()) return false;
        redoStack.push(cloneCues(cues));
        cues.clear();
        cues.addAll(undoStack.pop());
        return true;
    }

    public synchronized boolean redo() {
        if (redoStack.isEmpty()) return false;
        undoStack.push(cloneCues(cues));
        cues.clear();
        cues.addAll(redoStack.pop());
        return true;
    }

    private List<SubtitleCue> cloneCues(List<SubtitleCue> src) {
        List<SubtitleCue> copy = new ArrayList<>();
        for (SubtitleCue c : src) {
            copy.add(new SubtitleCue(c.cueId, c.startMs, c.endMs, c.originalText, c.translatedText));
        }
        return copy;
    }
}
