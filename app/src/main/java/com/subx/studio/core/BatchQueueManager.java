package com.subx.studio.core;

import android.net.Uri;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class BatchQueueManager {
    public static class QueueEntry {
        public final Uri uri;
        public final String displayName;
        public final long fileSizeBytes;
        public String status = "PENDING"; // PENDING, RUNNING, DONE, FAILED

        public QueueEntry(Uri uri, String displayName, long fileSizeBytes) {
            this.uri = uri;
            this.displayName = displayName;
            this.fileSizeBytes = fileSizeBytes;
        }
    }

    private static final BatchQueueManager INSTANCE = new BatchQueueManager();
    private final List<QueueEntry> queue = Collections.synchronizedList(new ArrayList<>());

    public static BatchQueueManager get() { return INSTANCE; }

    public void enqueue(Uri uri, String displayName, long sizeBytes) {
        if (uri == null) return;
        queue.add(new QueueEntry(uri, displayName != null ? displayName : "media", sizeBytes));
    }

    public QueueEntry pollNextPending() {
        synchronized (queue) {
            for (QueueEntry e : queue) {
                if ("PENDING".equals(e.status)) {
                    e.status = "RUNNING";
                    return e;
                }
            }
        }
        return null;
    }

    public int pendingCount() {
        int c = 0;
        synchronized (queue) {
            for (QueueEntry e : queue) if ("PENDING".equals(e.status)) c++;
        }
        return c;
    }

    public int totalCount() {
        return queue.size();
    }

    public List<QueueEntry> snapshot() {
        synchronized (queue) { return new ArrayList<>(queue); }
    }

    public void clearAll() {
        queue.clear();
    }

    public void clearCompleted() {
        synchronized (queue) {
            queue.removeIf(e -> "DONE".equals(e.status) || "FAILED".equals(e.status));
        }
    }
}
