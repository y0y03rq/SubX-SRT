package com.subx.studio.transcribe;

public class AudioTrackInfo {
    public final int trackIndex, sampleRate, channelCount;
    public final String mimeType, language;

    public AudioTrackInfo(int trackIndex, String mimeType, String language, int sampleRate, int channelCount) {
        this.trackIndex = trackIndex; this.mimeType = mimeType;
        this.language = (language != null && !language.isEmpty()) ? language : "und";
        this.sampleRate = sampleRate; this.channelCount = channelCount;
    }

    @Override
    public String toString() {
        return "Track #" + trackIndex + " (" + language + ", " + sampleRate + "Hz, " + channelCount + "ch)";
    }
}
