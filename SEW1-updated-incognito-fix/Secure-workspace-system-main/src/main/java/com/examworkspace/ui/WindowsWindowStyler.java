package com.examworkspace.ui;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.ptr.IntByReference;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Applies native Windows 10/11 DWM title-bar theming (dark/light immersive mode,
 * Windows 11 caption & border colors) and the multi-DPI Keystone window icon
 * without altering StageStyle.DECORATED or fullscreen lockdown behavior.
 */
public final class WindowsWindowStyler {

    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_PRE20H1 = 19;
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private static final int DWMWA_BORDER_COLOR = 34;
    private static final int DWMWA_CAPTION_COLOR = 35;
    private static final int DWMWA_TEXT_COLOR = 36;

    // Win32 COLORREF is 0x00BBGGRR
    private static final int DARK_CAPTION = colorRef(0x0c, 0x11, 0x1d);
    private static final int DARK_TEXT = colorRef(0xf1, 0xf5, 0xf9);
    private static final int DARK_BORDER = colorRef(0x22, 0x30, 0x49);

    private static final int LIGHT_CAPTION = colorRef(0xf1, 0xf5, 0xf9);
    private static final int LIGHT_TEXT = colorRef(0x0f, 0x17, 0x2a);
    private static final int LIGHT_BORDER = colorRef(0xcb, 0xd5, 0xe1);

    private static final String ATTACHED_KEY = "keystone.windowStyler.attached";

    private interface DwmApi extends Library {
        int DwmSetWindowAttribute(WinDef.HWND hwnd, int dwAttribute, IntByReference pvAttribute, int cbAttribute);
    }

    private static volatile DwmApi dwm;
    private static volatile boolean dwmAttempted;

    private WindowsWindowStyler() {
    }

    /** Attaches Keystone window icons and automatic Dark/Light native title-bar syncing. */
    public static void attach(Window window) {
        if (window == null) {
            return;
        }
        if (window instanceof Stage stage && stage.getIcons().isEmpty()) {
            try {
                stage.getIcons().setAll(BrandMark.windowIcons());
            } catch (Throwable ignored) {
            }
        }
        if (Boolean.TRUE.equals(window.getProperties().get(ATTACHED_KEY))) {
            syncAllOpenWindows(Theme.isDark());
            return;
        }
        window.getProperties().put(ATTACHED_KEY, Boolean.TRUE);
        window.addEventHandler(WindowEvent.WINDOW_SHOWN, e ->
                javafx.application.Platform.runLater(() -> syncAllOpenWindows(Theme.isDark())));
        if (window.isShowing()) {
            javafx.application.Platform.runLater(() -> syncAllOpenWindows(Theme.isDark()));
        }
    }

    /** Synchronizes native Win32 title bars for all visible top-level windows owned by this JVM. */
    public static void syncAllOpenWindows(boolean dark) {
        if (!Platform.isWindows()) {
            return;
        }
        DwmApi api = loadDwm();
        if (api == null) {
            return;
        }
        int ownPid = (int) ProcessHandle.current().pid();
        try {
            User32.INSTANCE.EnumWindows((hwnd, data) -> {
                try {
                    IntByReference pid = new IntByReference();
                    User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
                    if (pid.getValue() == ownPid && User32.INSTANCE.IsWindowVisible(hwnd)) {
                        applyToHwnd(api, hwnd, dark);
                    }
                } catch (Throwable ignored) {
                }
                return true;
            }, null);
        } catch (Throwable ignored) {
        }
    }

    private static void applyToHwnd(DwmApi api, WinDef.HWND hwnd, boolean dark) {
        IntByReference darkFlag = new IntByReference(dark ? 1 : 0);
        int hr = api.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, darkFlag, 4);
        if (hr != 0) {
            api.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_PRE20H1, darkFlag, 4);
        }
        // Windows 11 22000+ caption, text, and border tinting (harmlessly ignored on Windows 10)
        api.DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR,
                new IntByReference(dark ? DARK_CAPTION : LIGHT_CAPTION), 4);
        api.DwmSetWindowAttribute(hwnd, DWMWA_TEXT_COLOR,
                new IntByReference(dark ? DARK_TEXT : LIGHT_TEXT), 4);
        api.DwmSetWindowAttribute(hwnd, DWMWA_BORDER_COLOR,
                new IntByReference(dark ? DARK_BORDER : LIGHT_BORDER), 4);
    }

    private static DwmApi loadDwm() {
        if (!dwmAttempted) {
            dwmAttempted = true;
            try {
                dwm = Native.load("dwmapi", DwmApi.class);
            } catch (Throwable ignored) {
                dwm = null;
            }
        }
        return dwm;
    }

    private static int colorRef(int r, int g, int b) {
        return ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }
}
