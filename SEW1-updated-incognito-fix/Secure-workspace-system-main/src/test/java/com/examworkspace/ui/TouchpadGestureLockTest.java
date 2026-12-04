package com.examworkspace.ui;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TouchpadGestureLockTest {

    @Test
    void coversThreeAndFourFingerSwipesAndTaps() {
        assertTrue(TouchpadGestureLock.VALUES.contains("ThreeFingerSlideEnabled"));
        assertTrue(TouchpadGestureLock.VALUES.contains("FourFingerSlideEnabled"));
        assertTrue(TouchpadGestureLock.VALUES.contains("ThreeFingerTapEnabled"));
        assertTrue(TouchpadGestureLock.VALUES.contains("FourFingerTapEnabled"));
    }

    @Test
    void backupRoundTripKeepsMissingMarker() {
        Map<String, Integer> saved = new LinkedHashMap<>();
        saved.put("ThreeFingerSlideEnabled", 2);
        saved.put("FourFingerSlideEnabled", TouchpadGestureLock.MISSING);
        saved.put("ThreeFingerTapEnabled", 0);
        assertEquals(saved, TouchpadGestureLock.parseBackup(TouchpadGestureLock.formatBackup(saved)));
    }

    @Test
    void backupParserIgnoresGarbageAndForeignNames() {
        Map<String, Integer> parsed = TouchpadGestureLock.parseBackup(
                "junk\nSomethingElse=1\nFourFingerTapEnabled=abc\nThreeFingerSlideEnabled = 1\n");
        assertEquals(Map.of("ThreeFingerSlideEnabled", 1), parsed);
        assertTrue(TouchpadGestureLock.parseBackup(null).isEmpty());
    }
}
