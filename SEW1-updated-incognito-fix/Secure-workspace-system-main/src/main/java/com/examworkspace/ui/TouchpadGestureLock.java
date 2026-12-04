package com.examworkspace.ui;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinReg;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the Windows precision-touchpad three- and four-finger gestures off for
 * the exam and restores the student's own settings afterwards.
 *
 * <p>Writes the same per-user values the Settings app writes for "Nothing"
 * ({@code HKCU\Software\Microsoft\Windows\CurrentVersion\PrecisionTouchPad}),
 * so no admin rights are needed. Differences from the old guard:</p>
 * <ul>
 *   <li>values are CREATED when missing (a missing value means "Windows default",
 *       and the default is ON -- the old code skipped exactly that common case);</li>
 *   <li>taps are disabled too (the user accepted this);</li>
 *   <li>the original state is also saved to a small file, so a crash or power
 *       loss is healed on the next start;</li>
 *   <li>{@link #reassert()} re-applies the values if anything flips them back.</li>
 * </ul>
 */
final class TouchpadGestureLock {

    static final String KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\PrecisionTouchPad";
    static final List<String> VALUES = List.of(
            "ThreeFingerSlideEnabled", "FourFingerSlideEnabled",
            "ThreeFingerTapEnabled", "FourFingerTapEnabled");
    /** Saved-state marker for "the value did not exist before the exam". */
    static final int MISSING = -1;

    private static final Path BACKUP_FILE = Path.of(System.getProperty("user.home"),
            ".examworkspace", "touchpad-gestures.backup");

    private static final Map<String, Integer> saved = new LinkedHashMap<>();
    private static volatile boolean active;

    private TouchpadGestureLock() {
    }

    /** Disables the gestures. Never throws. */
    static synchronized void engage() {
        try {
            healFromBackup();
            if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, KEY)) {
                log("no precision touchpad settings key -- nothing to disable");
                return;
            }
            saved.clear();
            for (String value : VALUES) {
                saved.put(value, readOrMissing(value));
            }
            writeBackup(saved);
            active = true;
            int changed = applyZeros();
            broadcastSettingChange();
            log("three/four-finger gestures disabled (" + changed + " value(s) changed, read back "
                    + (allZero() ? "OK" : "NOT all 0") + ")");
        } catch (Throwable t) {
            log("could not disable touchpad gestures: " + t.getMessage());
        }
    }

    /** Re-applies 0 when something turned a gesture back on. Cheap; never throws. */
    static synchronized void reassert() {
        if (!active) {
            return;
        }
        try {
            if (applyZeros() > 0) {
                broadcastSettingChange();
                log("touchpad gesture value was turned back on -- disabled again");
            }
        } catch (Throwable ignored) {
        }
    }

    /** Puts the student's own settings back. Never throws. */
    static synchronized void release() {
        if (!active) {
            return;
        }
        active = false;
        try {
            restore(saved);
            saved.clear();
            deleteBackup();
            broadcastSettingChange();
            log("touchpad gestures restored");
        } catch (Throwable t) {
            log("touchpad gesture restore failed: " + t.getMessage());
        }
    }

    // ------------------------------------------------------------ registry

    private static int readOrMissing(String value) {
        try {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, value)) {
                return MISSING;
            }
            return Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, KEY, value);
        } catch (Throwable t) {
            return MISSING;
        }
    }

    private static int applyZeros() {
        int changed = 0;
        for (String value : VALUES) {
            try {
                if (readOrMissing(value) != 0) {
                    Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, value, 0);
                    changed++;
                }
            } catch (Throwable t) {
                log("could not write " + value + ": " + t.getMessage());
            }
        }
        return changed;
    }

    private static boolean allZero() {
        for (String value : VALUES) {
            if (readOrMissing(value) != 0) {
                return false;
            }
        }
        return true;
    }

    private static void restore(Map<String, Integer> original) {
        for (Map.Entry<String, Integer> e : original.entrySet()) {
            try {
                if (e.getValue() == MISSING) {
                    if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, e.getKey())) {
                        Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, e.getKey());
                    }
                } else {
                    Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, e.getKey(), e.getValue());
                }
            } catch (Throwable t) {
                log("could not restore " + e.getKey() + ": " + t.getMessage());
            }
        }
    }

    /** Tells running shell components the touchpad settings changed (async, bounded). */
    private static void broadcastSettingChange() {
        Thread t = new Thread(() -> {
            try {
                Memory area = new Memory(("PrecisionTouchPad".length() + 1) * 2L);
                area.setWideString(0, "PrecisionTouchPad");
                User32.INSTANCE.SendMessageTimeout(new WinDef.HWND(new Pointer(0xFFFF)), 0x001A,
                        new WinDef.WPARAM(0), new WinDef.LPARAM(Pointer.nativeValue(area)),
                        0x0002 /* SMTO_ABORTIFHUNG */, 200, new WinDef.DWORDByReference());
            } catch (Throwable ignored) {
            }
        }, "touchpad-setting-broadcast");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------- crash backup file

    private static void healFromBackup() {
        try {
            if (active || !Files.exists(BACKUP_FILE)) {
                return;
            }
            Map<String, Integer> stale = parseBackup(Files.readString(BACKUP_FILE, StandardCharsets.UTF_8));
            if (!stale.isEmpty()) {
                restore(stale);
                log("restored touchpad settings left over from an interrupted exam session");
            }
            deleteBackup();
        } catch (Throwable t) {
            log("could not read touchpad backup: " + t.getMessage());
        }
    }

    private static void writeBackup(Map<String, Integer> values) {
        try {
            Files.createDirectories(BACKUP_FILE.getParent());
            Files.writeString(BACKUP_FILE, formatBackup(values), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            log("could not write touchpad backup (restore on exit still works): " + e.getMessage());
        }
    }

    private static void deleteBackup() {
        try {
            Files.deleteIfExists(BACKUP_FILE);
        } catch (IOException | RuntimeException ignored) {
        }
    }

    /** Pure, visible to tests. */
    static String formatBackup(Map<String, Integer> values) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : values.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    /** Pure, visible to tests: ignores unknown names and garbage lines. */
    static Map<String, Integer> parseBackup(String text) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = line.substring(0, eq).trim();
            if (!VALUES.contains(name)) {
                continue;
            }
            try {
                out.put(name, Integer.parseInt(line.substring(eq + 1).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static void log(String message) {
        System.err.println("[SystemInputGuard] " + message);
    }
}
