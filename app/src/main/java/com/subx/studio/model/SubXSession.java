package com.subx.studio.model;
import java.util.ArrayList;
import java.util.List;
public final class SubXSession {
    public static final List<SubtitleCue> CUES = new java.util.concurrent.CopyOnWriteArrayList<>();
    public static String SOURCE_NAME = "subtitle";
    private SubXSession() {}
}
