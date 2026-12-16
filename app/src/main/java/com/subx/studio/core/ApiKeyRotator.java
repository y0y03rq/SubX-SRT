package com.subx.studio.core;

import java.util.ArrayList;
import java.util.List;

public class ApiKeyRotator {
    private final List<String> keys = new ArrayList<>();
    private int currentIndex = 0;

    public ApiKeyRotator(String rawMultilineKeys) {
        if (rawMultilineKeys != null) {
            for (String line : rawMultilineKeys.split("\r?\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) keys.add(trimmed);
            }
        }
    }

    public synchronized String nextKey() {
        if (keys.isEmpty()) return "";
        String key = keys.get(currentIndex % keys.size());
        currentIndex = (currentIndex + 1) % keys.size();
        return key;
    }

    public int count() {
        return keys.size();
    }
}
