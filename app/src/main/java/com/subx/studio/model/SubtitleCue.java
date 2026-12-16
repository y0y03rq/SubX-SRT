package com.subx.studio.model;

public class SubtitleCue {
    public int index;
    public long startMs;
    public long endMs;
    public String originalText;
    public String translatedText;

    public SubtitleCue(int index, long startMs, long endMs, String originalText, String translatedText) {
        this.index = index;
        this.startMs = startMs;
        this.endMs = endMs;
        this.originalText = originalText;
        this.translatedText = translatedText;
    }

    public void shift(long deltaMs) {
        this.startMs = Math.max(0, this.startMs + deltaMs);
        this.endMs = Math.max(this.startMs + 100, this.endMs + deltaMs);
    }
}
