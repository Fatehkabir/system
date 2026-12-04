package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Kiosk-style system input guard for the student exam lockdown.
 *
 * <p>The lockdown window itself (fullscreen + always-on-top + hidden taskbar, see
 * {@link ExamWorkspaceApp#enterExamLockdown()}) still leaves two holes that let a
 * student reach the rest of Windows while an exam is running:</p>
 *
 * <ol>
 *   <li><b>The Windows key.</b> A plain press opens the Start menu, and Win+Tab /
 *       Win+D / Win+arrow ... switch apps, show the desktop, or snap windows.</li>
 *   <li><b>Laptop touchpad swipes.</b> Precision touchpads feed three- and
 *       four-finger swipes straight to the Windows shell (Task View, app switcher,
 *       virtual-desktop switching). Those gestures never travel through the keyboard
 *       input queue, so no keyboard filter can see them, and switching to an empty
 *       virtual desktop changes no foreground process -- so the violation monitor
 *       never fires either.</li>
 * </ol>
 *
 * <p>This guard closes both holes with three independent layers:</p>
 *
 * <ol>
 *   <li><b>Low-level keyboard hook</b> ({@code WH_KEYBOARD_LL}) that swallows both
 *       Windows keys (press and release) and the classic system-switch combinations
 *       (Alt+Tab, Alt+Esc, Alt+F4, Alt+Space, Ctrl+Esc, Ctrl+Shift+Esc) before any
 *       application sees them. This also kills the keystroke combinations that
 *       non-precision touchpad drivers (Synaptics/ELAN) synthesize for gestures,
 *       e.g. Ctrl+Win+Left/Right. Normal typing, shortcuts and copy/paste are never
 *       blocked, so the in-app exam editor keeps working.</li>
 *   <li><b>Foreground watchdog</b> (every 500 ms) that re-asserts the exam window
 *       whenever the foreground falls to a <i>Windows shell surface</i> -- Start menu,
 *       Task View, search/toast hosts, or the bare desktop (which is what a virtual
 *       desktop switch leaves in front). It deliberately does nothing while a real
 *       application holds the foreground: students must keep using their allowed apps
 *       (Calculator, VS Code, ...), and disallowed apps are already handled by
 *       {@code StudentRoomMonitor} (screenshot + violation + lock).</li>
 *   <li><b>Precision-touchpad gesture suppression</b> (best-effort, reversible):
 *       while engaged, {@code ThreeFingerSlideEnabled} and {@code FourFingerSlideEnabled}
 *       under {@code HKCU\Software\Microsoft\Windows\CurrentVersion\PrecisionTouchPad}
 *       are set to 0 -- exactly the values the Windows Settings app writes for the
 *       "Nothing" option. The original values are saved and restored when the guard
 *       releases (and on JVM shutdown). Values are only touched when they already
 *       exist, i.e. on machines that actually have a precision touchpad, and the key
 *       is never created.</li>
 * </ol>
 *
 * <p>Safety properties:</p>
 * <ul>
 *   <li>Engage/release are idempotent and always paired with the lockdown lifecycle.</li>
 *   <li>The hook callback catches every {@link Throwable} and returns in constant
 *       time -- a slow or throwing low-level hook gets silently removed by Windows.</li>
 *   <li>The OS removes the hook automatically if this process dies; the touchpad
 *       values are restored via a JVM shutdown hook on every graceful exit.</li>
 *   <li>The watchdog self-heals: if the hook thread ever dies it reinstalls it.</li>
 *   <li>On non-Windows systems everything degrades to a silent no-op (same approach
 *       as {@link com.examworkspace.monitor.ForegroundMonitor}).</li>
 * </ul>
 */
public final class SystemInputGuard {

    private static final String LOG_PREFIX = "[SystemInputGuard] ";
    private static final String WINDOW_TITLE = AppInfo.WINDOW_TITLE;

    /** Precision-touchpad registry key that stores the Settings-app gesture choices. */
    private static final String TOUCHPAD_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\PrecisionTouchPad";
    /**
     * 0 = the "Nothing" option in Settings > Touchpad > Three-/Four-finger gestures.
     * Disables the app switcher / Task View / virtual-desktop slide gestures.
     */
    private static final List<String> TOUCHPAD_GESTURE_VALUES =
            List.of("ThreeFingerSlideEnabled", "FourFingerSlideEnabled");

    // ---- Virtual-key codes (WinUser.VK_* is not typed in JNA for all of these) ----
    private static final int VK_ESCAPE = 0x1B;
    private static final int VK_TAB = 0x09;
    private static final int VK_SPACE = 0x20;
    private static final int VK_F4 = 0x73;
    private static final int VK_LWIN = 0x5B;
    private static final int VK_RWIN = 0x5C;
    private static final int VK_CONTROL = 0x11;
    /** ALT key, used for the standard "tap ALT to gain SetForegroundWindow rights" trick. */
    private static final int VK_MENU = 0x12;

    /** KBDLLHOOKSTRUCT flag: the event was generated while an ALT key was held. */
    static final int LLKHF_ALTDOWN = 0x20;
    /** KBDLLHOOKSTRUCT flag: the event is a key release. */
    static final int LLKHF_UP = 0x80;

    // ---- Window management ----
    private static final int SW_SHOW = 5;
    private static final int SW_MINIMIZE = 6;
    private static final int SW_RESTORE = 9;
    private static final int SWP_NOSIZE = 0x1;
    private static final int SWP_NOMOVE = 0x2;
    private static final int SWP_SHOWWINDOW = 0x40;
    private static final WinDef.HWND HWND_TOPMOST = new WinDef.HWND(new Pointer(-1));

    /**
     * Processes whose windows are Windows-shell surfaces, never real student apps.
     * Matching is on the lowercase exe basename (path and ".exe" ignored, same
     * normalization the BrowserUrlAgent uses for chrome/chrome.exe).
     */
    private static final Set<String> SHELL_PROCESSES = Set.of(
            "explorer",                  // desktop (Progman/WorkerW), Task View host
            "startmenuexperiencehost",   // Start menu
            "shellexperiencehost",       // Win10 flyouts: volume, clock, notification toasts
            "searchhost",                // search flyout
            "textinputhost",             // emoji / input flyout
            "runtimebroker",             // toast notifications
            "widgets",                   // Win11 widgets board
            "widgetboard");

    /**
     * Top-level window classes that only Windows-shell surfaces use. Class names are
     * lowercased before comparison. The exam window is never one of these.
     */
    private static final Set<String> SHELL_WINDOW_CLASSES = Set.of(
            "shell_traywnd",
            "shell_secondarytraywnd",
            "progman",                       // bare desktop
            "workerw",                       // desktop wallpaper layer
            "xamlexplorerhostislandwindow",  // Win11 Task View
            "multitaskingviewframe",         // Win10 Task View
            "windows.ui.composition",        // Win11 Start menu / shell flyouts
            "windows.ui.core.corewindow",    // Win10 shell flyouts / toasts
            "notifyiconoverflowwindow",
            "toplevelwindowforoverflowxamlisland");

    // ---- Lifecycle state ----
    private static final Object LIFECYCLE_LOCK = new Object();
    private static volatile boolean engaged = false;
    private static volatile boolean shutdownHookInstalled = false;

    private static volatile WinUser.HHOOK hookHandle;
    private static volatile WinUser.LowLevelKeyboardProc hookProc;
    private static volatile Thread hookThread;
    /** Windows thread id of the hook pump thread (needed for PostThreadMessage). */
    private static volatile int hookWinThreadId;
    private static volatile ScheduledExecutorService watchdog;
    /** Consecutive ticks in which the foreground was not ours (shell surfaces only). */
    private static volatile int foreignForegroundTicks;
    private static final Map<String, Integer> savedTouchpadValues = new HashMap<>();

    private SystemInputGuard() {
    }

    // ---------------------------------------------------------------- lifecycle

    /**
     * Arms the guard. Called from {@code enterExamLockdown()}; safe to call any
     * number of times (repeat calls are no-ops) and on any operating system.
     */
    public static void engage() {
        synchronized (LIFECYCLE_LOCK) {
            if (engaged) {
                return;
            }
            engaged = true;
            foreignForegroundTicks = 0;
            log("engaged");
            if (!Platform.isWindows()) {
                log("non-Windows platform -- keyboard/gesture lock is inactive (monitor keeps working)");
                return;
            }
            try {
                suppressTouchpadGestures();
            } catch (Throwable t) {
                log("touchpad gesture suppression unavailable: " + t.getMessage());
            }
            try {
                installKeyboardHook();
            } catch (Throwable t) {
                log("keyboard hook could not be installed: " + t.getMessage());
            }
            try {
                startWatchdog();
            } catch (Throwable t) {
                log("foreground watchdog could not be started: " + t.getMessage());
            }
            ensureShutdownHook();
        }
    }

    /**
     * Disarms the guard and restores everything the engage() step changed.
     * Called from {@code exitExamLockdown()}; safe to call any number of times.
     */
    public static void release() {
        synchronized (LIFECYCLE_LOCK) {
            if (!engaged) {
                return;
            }
            engaged = false;
            stopWatchdog();
            uninstallKeyboardHook();
            if (Platform.isWindows()) {
                try {
                    restoreTouchpadGestures();
                } catch (Throwable t) {
                    log("touchpad gesture restore failed: " + t.getMessage());
                }
            }
            log("released");
        }
    }

    /** Visible to tests: whether the guard currently believes it is engaged. */
    static boolean isEngaged() {
        return engaged;
    }

    private static void ensureShutdownHook() {
        if (shutdownHookInstalled) {
            return;
        }
        shutdownHookInstalled = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                if (engaged) {
                    try {
                        restoreTouchpadGestures();
                    } catch (Throwable ignored) {
                    }
                }
            }, "exam-input-guard-cleanup"));
        } catch (Throwable t) {
            log("shutdown hook could not be registered: " + t.getMessage());
        }
    }

    // ------------------------------------------------------------- layer 1: hook

    private static void installKeyboardHook() {
        if (hookThread != null && hookThread.isAlive()) {
            return;
        }
        hookProc = SystemInputGuard::lowLevelKeyboardProc;
        Runnable pump = () -> {
            hookWinThreadId = Kernel32.INSTANCE.GetCurrentThreadId();
            try {
                hookHandle = User32.INSTANCE.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, hookProc, null, 0);
                if (hookHandle == null) {
                    log("SetWindowsHookEx failed -- the keyboard layer is inactive this session");
                    return;
                }
                log("low-level keyboard hook installed (Win key and system combos blocked)");
                WinUser.MSG msg = new WinUser.MSG();
                // A low-level hook is only serviced while its installing thread pumps
                // messages -- this loop is the pump.
                while (engaged) {
                    int result = User32.INSTANCE.GetMessage(msg, null, 0, 0);
                    if (result <= 0) {
                        break; // WM_QUIT (uninstall) or pump error
                    }
                    User32.INSTANCE.TranslateMessage(msg);
                    User32.INSTANCE.DispatchMessage(msg);
                }
            } catch (Throwable t) {
                log("keyboard hook pump stopped: " + t.getMessage());
            } finally {
                try {
                    WinUser.HHOOK handle = hookHandle;
                    if (handle != null) {
                        User32.INSTANCE.UnhookWindowsHookEx(handle);
                    }
                } catch (Throwable ignored) {
                }
                hookHandle = null;
                hookWinThreadId = 0;
            }
        };
        hookThread = new Thread(pump, "exam-input-guard-hook");
        hookThread.setDaemon(true);
        hookThread.start();
    }

    private static void uninstallKeyboardHook() {
        int threadId = hookWinThreadId;
        if (threadId != 0) {
            try {
                User32.INSTANCE.PostThreadMessage(threadId, WinUser.WM_QUIT,
                        new WinDef.WPARAM(0), new WinDef.LPARAM(0));
            } catch (Throwable t) {
                log("could not signal the hook pump: " + t.getMessage());
            }
        }
        hookThread = null;
        hookProc = null;
    }

    /**
     * The actual WH_KEYBOARD_LL callback. Runs on the hook pump thread with every
     * keystroke of the whole session, so it must stay tiny and exception-free.
     */
    private static WinDef.LRESULT lowLevelKeyboardProc(int nCode, WinDef.WPARAM wParam,
                                                       WinUser.KBDLLHOOKSTRUCT info) {
        try {
            if (nCode >= 0 && info != null && shouldBlockKey(info.vkCode, info.flags, isCtrlDown())) {
                return new WinDef.LRESULT(1); // swallow the key before any app or the shell sees it
            }
        } catch (Throwable t) {
            // Never let an exception cross back into native code.
        }
        try {
            // Forward the original KBDLLHOOKSTRUCT pointer so any other installed
            // keyboard hook keeps seeing a well-formed event.
            WinDef.LPARAM lParam = info != null
                    ? new WinDef.LPARAM(Pointer.nativeValue(info.getPointer()))
                    : new WinDef.LPARAM(0);
            return User32.INSTANCE.CallNextHookEx(null, nCode, wParam, lParam);
        } catch (Throwable t) {
            return new WinDef.LRESULT(0);
        }
    }

    /** Convenience overload used by the hook: reads the live Ctrl state. */
    static boolean shouldBlockKey(int vkCode, int hookFlags) {
        return shouldBlockKey(vkCode, hookFlags, isCtrlDown());
    }

    /**
     * The block decision -- pure logic so tests can verify exactly what is and is
     * not swallowed while the guard is engaged.
     *
     * @param vkCode    virtual-key code from KBDLLHOOKSTRUCT
     * @param hookFlags KBDLLHOOKSTRUCT flags (LLKHF_ALTDOWN / LLKHF_UP / ...)
     * @param ctrlDown  whether Ctrl is currently held (GetAsyncKeyState)
     * @return true when the key must be swallowed before it reaches any app
     */
    static boolean shouldBlockKey(int vkCode, int hookFlags, boolean ctrlDown) {
        boolean altDown = (hookFlags & LLKHF_ALTDOWN) != 0;
        // 1) Windows keys: block press AND release. This kills the Start menu and
        //    every Win+X combination (Win+Tab, Win+D, Win+E, Win+L, Win+arrow ...).
        if (vkCode == VK_LWIN || vkCode == VK_RWIN) {
            return true;
        }
        // 2) Alt+Tab / Alt+Esc -- application and window switching.
        if (altDown && (vkCode == VK_TAB || vkCode == VK_ESCAPE)) {
            return true;
        }
        // 3) Alt+F4 (closes the window) and Alt+Space (window system menu:
        //    move/size/minimize/close) -- both could escape the fullscreen shell.
        if (altDown && (vkCode == VK_F4 || vkCode == VK_SPACE)) {
            return true;
        }
        // 4) Ctrl+Esc opens the Start menu and Ctrl+Shift+Esc opens Task Manager.
        if (vkCode == VK_ESCAPE && ctrlDown) {
            return true;
        }
        return false;
    }

    private static boolean isCtrlDown() {
        try {
            return (User32.INSTANCE.GetAsyncKeyState(VK_CONTROL) & 0x8000) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------ layer 2: watchdog

    private static void startWatchdog() {
        if (watchdog != null) {
            return;
        }
        watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "exam-input-guard-watchdog");
            t.setDaemon(true);
            return t;
        });
        watchdog.scheduleWithFixedDelay(SystemInputGuard::watchdogTick, 500, 500, TimeUnit.MILLISECONDS);
    }

    private static void stopWatchdog() {
        ScheduledExecutorService w = watchdog;
        watchdog = null;
        foreignForegroundTicks = 0;
        if (w != null) {
            w.shutdownNow();
        }
    }

    private static void watchdogTick() {
        try {
            if (!engaged) {
                return;
            }
            // Self-heal: if the hook thread died (message pump error, ...), reinstall it.
            Thread ht = hookThread;
            if (ht == null || !ht.isAlive()) {
                installKeyboardHook();
            }

            WinDef.HWND foreground = User32.INSTANCE.GetForegroundWindow();
            if (foreground == null) {
                // No foreground window = bare desktop = what a virtual-desktop switch
                // or "show desktop" leaves in front. Take the exam window back.
                onShellForeground();
                return;
            }
            if (isOwnWindow(foreground)) {
                foreignForegroundTicks = 0;
                return;
            }
            // Only shell surfaces are fought here. A real application in the
            // foreground is legitimate (allowed apps) or the violation monitor's
            // business (disallowed apps) -- never ours.
            if (isShellSurface(foreground)) {
                onShellForeground();
            } else {
                foreignForegroundTicks = 0;
            }
        } catch (Throwable t) {
            // The watchdog must never die.
        }
    }

    private static void onShellForeground() {
        foreignForegroundTicks++;
        WinDef.HWND hwnd = findExamWindow();
        if (hwnd == null) {
            return;
        }
        try {
            User32.INSTANCE.SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW);
            if (foreignForegroundTicks <= 3) {
                // Gentle path: the ALT tap grants SetForegroundWindow rights to this
                // process; shell flyouts (Start, Task View, toasts) close as soon as
                // they lose activation.
                tapAltKey();
                User32.INSTANCE.SetForegroundWindow(hwnd);
            } else {
                // Firm path (~2 s lost): minimize + restore reliably steals focus back.
                User32.INSTANCE.ShowWindow(hwnd, SW_MINIMIZE);
                User32.INSTANCE.ShowWindow(hwnd, SW_RESTORE);
                User32.INSTANCE.SetForegroundWindow(hwnd);
                foreignForegroundTicks = 0;
            }
        } catch (Throwable t) {
            log("foreground re-assert failed: " + t.getMessage());
        }
    }

    private static void tapAltKey() {
        try {
            WinUser.INPUT[] inputs = new WinUser.INPUT[2];
            inputs[0] = keyboardInput(VK_MENU, 0);
            inputs[1] = keyboardInput(VK_MENU, WinUser.KEYBDINPUT.KEYEVENTF_KEYUP);
            User32.INSTANCE.SendInput(new WinDef.DWORD(inputs.length), inputs, inputs[0].size());
        } catch (Throwable t) {
            log("ALT tap failed: " + t.getMessage());
        }
    }

    private static WinUser.INPUT keyboardInput(int virtualKey, int flags) {
        WinUser.INPUT input = new WinUser.INPUT();
        input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD);
        WinUser.KEYBDINPUT ki = new WinUser.KEYBDINPUT();
        ki.wVk = new WinDef.WORD(virtualKey);
        ki.wScan = new WinDef.WORD(0);
        ki.dwFlags = new WinDef.DWORD(flags);
        ki.time = new WinDef.DWORD(0);
        ki.dwExtraInfo = new BaseTSD.ULONG_PTR(0);
        input.input.ki = ki;
        input.input.setType(WinUser.KEYBDINPUT.class);
        return input;
    }

    private static WinDef.HWND findExamWindow() {
        try {
            WinDef.HWND byTitle = User32.INSTANCE.FindWindow(null, WINDOW_TITLE);
            if (byTitle != null && isOwnWindow(byTitle)) {
                return byTitle;
            }
        } catch (Throwable ignored) {
        }
        // Fallback: any visible top-level window of this process titled "Keystone ..." or legacy "Exam Workspace ..."
        final WinDef.HWND[] found = new WinDef.HWND[1];
        try {
            User32.INSTANCE.EnumWindows((hwnd, data) -> {
                if (isOwnWindow(hwnd) && User32.INSTANCE.IsWindowVisible(hwnd)) {
                    char[] buf = new char[64];
                    int len = User32.INSTANCE.GetWindowText(hwnd, buf, 64);
                    String title = new String(buf, 0, Math.max(0, len));
                    if (AppInfo.startsWithOwnWindowTitle(title)) {
                        found[0] = hwnd;
                        return false;
                    }
                }
                return true;
            }, null);
        } catch (Throwable ignored) {
        }
        return found[0];
    }

    private static boolean isOwnWindow(WinDef.HWND hwnd) {
        IntByReference pid = new IntByReference();
        User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
        return pid.getValue() == currentPid();
    }

    private static int currentPid() {
        return (int) ProcessHandle.current().pid();
    }

    /** Pure logic, visible to tests: does this process basename belong to the shell? */
    static boolean isShellProcessName(String executablePathOrName) {
        String name = normalizeProcess(executablePathOrName);
        return name != null && SHELL_PROCESSES.contains(name);
    }

    /** Pure logic, visible to tests: does this window class belong to shell surfaces? */
    static boolean isShellWindowClass(String windowClass) {
        if (windowClass == null) {
            return false;
        }
        return SHELL_WINDOW_CLASSES.contains(windowClass.toLowerCase(Locale.ROOT).trim());
    }

    private static boolean isShellSurface(WinDef.HWND hwnd) {
        IntByReference pid = new IntByReference();
        User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
        String command = null;
        try {
            command = ProcessHandle.of(pid.getValue())
                    .map(h -> h.info().command().orElse(null))
                    .orElse(null);
        } catch (Throwable ignored) {
        }
        if (isShellProcessName(command)) {
            return true;
        }
        try {
            char[] buf = new char[256];
            int len = User32.INSTANCE.GetClassName(hwnd, buf, 256);
            return isShellWindowClass(new String(buf, 0, Math.max(0, len)));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String normalizeProcess(String pathOrName) {
        if (pathOrName == null || pathOrName.isBlank()) {
            return null;
        }
        String name = pathOrName.replace('/', '\\');
        int slash = name.lastIndexOf('\\');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.toLowerCase(Locale.ROOT).trim();
        if (name.endsWith(".exe")) {
            name = name.substring(0, name.length() - 4);
        }
        return name;
    }

    // -------------------------------------------------- layer 3: touchpad gestures

    private static void suppressTouchpadGestures() {
        savedTouchpadValues.clear();
        for (String value : TOUCHPAD_GESTURE_VALUES) {
            try {
                if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, TOUCHPAD_KEY, value)) {
                    continue; // no precision touchpad (or gesture never configured) -- leave untouched
                }
                int current = Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, TOUCHPAD_KEY, value);
                savedTouchpadValues.put(value, current);
                if (current != 0) {
                    Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, TOUCHPAD_KEY, value, 0);
                    log("touchpad gesture '" + value + "' suppressed (was " + current + ")");
                }
            } catch (Throwable t) {
                log("could not suppress touchpad gesture '" + value + "': " + t.getMessage());
            }
        }
    }

    private static void restoreTouchpadGestures() {
        for (Map.Entry<String, Integer> e : savedTouchpadValues.entrySet()) {
            try {
                Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, TOUCHPAD_KEY, e.getKey(), e.getValue());
                log("touchpad gesture '" + e.getKey() + "' restored to " + e.getValue());
            } catch (Throwable t) {
                log("could not restore touchpad gesture '" + e.getKey() + "': " + t.getMessage());
            }
        }
        savedTouchpadValues.clear();
    }

    private static void log(String message) {
        System.err.println(LOG_PREFIX + message);
    }
}
