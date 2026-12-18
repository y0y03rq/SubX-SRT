package com.subx.studio.model;

public class TaskItem {
    public String taskId;
    public String contentFingerprint;
    public String displayName;
    public String sourceUri;
    public String outputTreeUri;
    public int selectedAudioTrack;
    public long durationMs;
    public long fileSizeBytes;
    public TaskStatus status;
    public int progressPercent;
    public String currentStage;
    public String errorMessage;
    public String settingsSnapshotJson;
    public long createdAt;
    public long updatedAt;

    public TaskItem(String taskId, String contentFingerprint, String displayName, String sourceUri) {
        this.taskId = taskId;
        this.contentFingerprint = contentFingerprint;
        this.displayName = displayName;
        this.sourceUri = sourceUri;
        this.selectedAudioTrack = 0;
        this.status = TaskStatus.QUEUED;
        this.progressPercent = 0;
        this.currentStage = "Queued";
        this.errorMessage = "";
        this.settingsSnapshotJson = "{}";
        long now = System.currentTimeMillis();
        this.createdAt = now;
        this.updatedAt = now;
    }
}
