package com.examworkspace;

import java.util.List;
import java.util.Locale;

/**
 * Single source of truth for user-facing application branding.
 * Package names, database names, and storage paths remain unchanged for compatibility.
 */
public final class AppInfo {

    public static final String NAME = "Keystone";
    public static final String TAGLINE = "Secure Exam Workspace";
    public static final String WINDOW_TITLE = NAME;

    /** Lower-case title fragments that identify our own windows (new + legacy). */
    public static final List<String> OWN_TITLE_MARKERS = List.of("keystone", "exam workspace");

    private AppInfo() {
    }

    public static boolean matchesOwnWindowTitle(String windowTitle) {
        if (windowTitle == null || windowTitle.isBlank()) {
            return false;
        }
        String lower = windowTitle.toLowerCase(Locale.ROOT).trim();
        for (String marker : OWN_TITLE_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean startsWithOwnWindowTitle(String windowTitle) {
        if (windowTitle == null || windowTitle.isBlank()) {
            return false;
        }
        String lower = windowTitle.toLowerCase(Locale.ROOT).trim();
        for (String marker : OWN_TITLE_MARKERS) {
            if (lower.startsWith(marker)) {
                return true;
            }
        }
        return false;
    }
}
