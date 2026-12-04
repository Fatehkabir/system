package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import com.examworkspace.monitor.AppVerdict;
import com.examworkspace.monitor.ForegroundMonitor;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Kiosk-style system input guard for the student exam lockdown.
 *
 * <p>Layers (all exam-lockdown-only, all released by {@link #release()}):</p>
 * <ol>
 *   <li><b>Low-level keyboard hook</b> that swallows the Windows keys and the system
 *       switch combinations (Alt+Tab, Alt+Esc, Alt+F4, Alt+Space, Ctrl+Esc,
 *       Ctrl+Shift+Esc). Normal typing and shortcuts are never blocked.</li>
 *   <li><b>Touchpad gesture lock</b> ({@link TouchpadGestureLock}): three- and
 *       four-finger swipes and taps are turned off in the per-user precision
 *       touchpad settings (values are created when missing, checked again every
 *       ~2 s, and restored on exit or on the next start after a crash).</li>
 *   <li><b>Event-driven foreground guard.</b> A WinEvent hook reacts the moment the
 *       foreground changes, a window is minimised, or windows are cloaked by a
 *       virtual-desktop switch; a 250 ms watchdog backs it up. Rules
 *       ({@link ForegroundPolicy}):
 *       <ul>
 *         <li>Shell surface, empty desktop, or a disallowed app in front: the exam
 *             window is taken back at once -- if a desktop switch happened, the exam
 *             window is moved onto the desktop now on screen.</li>
 *         <li>An allowed app (or system UI) in front: it stays in front of the exam,
 *             but every disallowed window stacked above the exam is pushed back
 *             under it, so background apps no longer surface around the allowed
 *             app.</li>
 *         <li>Exam in front: its always-on-top flag is re-applied natively if lost.</li>
 *       </ul>
 *       The old minimize+restore trick is gone: minimising the exam window made
 *       Windows bring every background window forward.</li>
 * </ol>
 *
 * <p>The allowed-app rules come from {@code StudentRoomMonitor#verdictFor} via
 * {@link #setAppJudge(AppJudge)}, so the guard and the violation monitor always
 * agree. Without a judge (or before the room's list is loaded) the guard behaves
 * like before and only fights shell surfaces.</p>
 *
 * <p>Safety: idempotent engage/release; native callbacks catch every Throwable;
 * calls on foreign windows are asynchronous and skip hung windows; the OS drops
 * all hooks if the process dies; non-Windows systems get a silent no-op.</p>
 */
public final class SystemInputGuard {

    private static final String LOG_PREFIX = "[SystemInputGuard] ";
    private static final String WINDOW_TITLE = AppInfo.WINDOW_TITLE;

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
    private static final int SW_RESTORE = 9;
    private static final int SW_SHOWNOACTIVATE = 4;
    private static final int SWP_NOSIZE = 0x1;
    private static final int SWP_NOMOVE = 0x2;
    private static final int SWP_NOACTIVATE = 0x10;
    private static final int SWP_SHOWWINDOW = 0x40;
    private static final int SWP_NOOWNERZORDER = 0x200;
    private static final int SWP_ASYNCWINDOWPOS = 0x4000;
    private static final int GWL_EXSTYLE = -20;
    private static final int WS_EX_TOPMOST = 0x8;
    private static final int GA_ROOTOWNER = 3;
    private static final int DWMWA_CLOAKED = 14;
    private static final WinDef.HWND HWND_TOPMOST = new WinDef.HWND(new Pointer(-1));
    private static final WinDef.HWND HWND_NOTOPMOST = new WinDef.HWND(new Pointer(-2));

    // ---- WinEvent ids ----
    private static final int EVENT_SYSTEM_FOREGROUND = 0x0003;
    private static final int EVENT_SYSTEM_MINIMIZESTART = 0x0016;
    private static final int EVENT_OBJECT_CLOAKED = 0x8017;
    private static final int EVENT_OBJECT_UNCLOAKED = 0x8018;
    private static final int WINEVENT_OUTOFCONTEXT = 0x0;
    private static final int WINEVENT_SKIPOWNPROCESS = 0x2;

    private static final long WATCHDOG_PERIOD_MS = 250;
    /** Second look after an event: JavaFX re-stacks its window right after (de)activation. */
    private static final long FOLLOW_UP_MS = 150;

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

    /** Lets the guard ask the room monitor whether a window's app is allowed. */
    @FunctionalInterface
    public interface AppJudge {
        AppVerdict judge(ForegroundMonitor.ActiveProcess process);
    }

    private interface User32Extra extends Library {
        boolean IsIconic(WinDef.HWND hwnd);

        boolean IsHungAppWindow(WinDef.HWND hwnd);
    }

    private interface DwmApi extends Library {
        int DwmGetWindowAttribute(WinDef.HWND hwnd, int attribute, IntByReference value, int size);
    }

    // ---- Lifecycle state ----
    private static final Object LIFECYCLE_LOCK = new Object();
    private static volatile boolean engaged = false;
    private static volatile boolean shutdownHookInstalled = false;

    private static volatile WinUser.HHOOK hookHandle;
    private static volatile WinUser.LowLevelKeyboardProc hookProc;
    /** Strong reference: JNA callbacks must not be garbage-collected while hooked. */
    private static volatile WinUser.WinEventProc winEventProc;
    private static final List<WinNT.HANDLE> winEventHooks = new ArrayList<>();
    private static volatile Thread hookThread;
    /** Windows thread id of the hook pump thread (needed for PostThreadMessage). */
    private static volatile int hookWinThreadId;
    private static volatile ScheduledExecutorService watchdog;
    private static final AtomicBoolean tickPending = new AtomicBoolean(false);
    private static volatile VirtualDesktops virtualDesktops;

    private static volatile AppJudge appJudge;
    /** Told each time a non-allowed app is pushed away from the foreground (may be null). */
    private static volatile java.util.function.Consumer<ForegroundMonitor.ActiveProcess> blockedListener;
    private static volatile long lastStudentLaunchMs;

    // ---- per-episode reclaim state (watchdog thread only) ----
    private static WinDef.HWND reclaimTarget;
    private static int reclaimAttempts;
    private static long lastReclaimMs;
    private static long lastReclaimLogMs;
    private static int tickCount;

    // ---- caches (watchdog thread only) ----
    private record ProcInfo(String path, long startMs, long readAt) {
    }

    private static final Map<Integer, ProcInfo> procCache = new ConcurrentHashMap<>();
    private static Set<Long> childPids = Set.of();
    private static long childPidsReadAt;

    private static volatile User32Extra user32Extra;
    private static volatile DwmApi dwm;
    private static volatile boolean nativeExtrasTried;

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
            resetEpisode();
            log("engaged");
            if (!Platform.isWindows()) {
                log("non-Windows platform -- keyboard/gesture lock is inactive (monitor keeps working)");
                return;
            }
            try {
                TouchpadGestureLock.engage();
            } catch (Throwable t) {
                log("touchpad gesture suppression unavailable: " + t.getMessage());
            }
            try {
                installHooks();
            } catch (Throwable t) {
                log("input hooks could not be installed: " + t.getMessage());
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
            uninstallHooks();
            if (Platform.isWindows()) {
                try {
                    TouchpadGestureLock.release();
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

    /**
     * Registers (or clears with null) the allowed-app judge of the running room.
     * Without one the guard only fights Windows shell surfaces.
     */
    public static void setAppJudge(AppJudge judge) {
        appJudge = judge;
        requestCheck();
    }

    /**
     * Registers (or clears with null) the listener told about every blocked attempt:
     * a non-allowed app took the foreground and the guard pushed it away. The guard
     * blocks so fast that the monitor's sustained-foreground flag rarely fires, so the
     * room monitor counts these attempts instead.
     */
    public static void setBlockedListener(java.util.function.Consumer<ForegroundMonitor.ActiveProcess> listener) {
        blockedListener = listener;
    }

    /**
     * Tells the guard the student just launched an app or website from the room,
     * so its windows (splash screens, launcher processes) are not pushed back while
     * they start. The violation monitor still judges them as usual.
     */
    public static void noteStudentLaunch() {
        lastStudentLaunchMs = System.currentTimeMillis();
    }

    /** Asks the guard to re-check the foreground now (coalesced, non-blocking). */
    public static void requestCheck() {
        ScheduledExecutorService w = watchdog;
        if (w == null || !engaged) {
            return;
        }
        if (tickPending.compareAndSet(false, true)) {
            try {
                w.execute(() -> {
                    tickPending.set(false);
                    watchdogTick();
                });
                w.schedule(SystemInputGuard::watchdogTick, FOLLOW_UP_MS, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                tickPending.set(false);
            }
        }
    }

    private static void ensureShutdownHook() {
        if (shutdownHookInstalled) {
            return;
        }
        shutdownHookInstalled = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    TouchpadGestureLock.release();
                } catch (Throwable ignored) {
                }
            }, "exam-input-guard-cleanup"));
        } catch (Throwable t) {
            log("shutdown hook could not be registered: " + t.getMessage());
        }
    }

    // ------------------------------------------------------- layer 1: hooks

    private static void installHooks() {
        if (hookThread != null && hookThread.isAlive()) {
            return;
        }
        hookProc = SystemInputGuard::lowLevelKeyboardProc;
        winEventProc = (hook, event, hwnd, idObject, idChild, thread, time) -> {
            try {
                if (engaged) {
                    requestCheck();
                }
            } catch (Throwable ignored) {
                // never let an exception cross back into native code
            }
        };
        Runnable pump = () -> {
            hookWinThreadId = Kernel32.INSTANCE.GetCurrentThreadId();
            try {
                hookHandle = User32.INSTANCE.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, hookProc, null, 0);
                if (hookHandle == null) {
                    log("SetWindowsHookEx failed -- the keyboard layer is inactive this session");
                } else {
                    log("low-level keyboard hook installed (Win key and system combos blocked)");
                }
                installWinEventHooks();
                if (hookHandle == null && winEventHooks.isEmpty()) {
                    return;
                }
                WinUser.MSG msg = new WinUser.MSG();
                // Low-level and out-of-context WinEvent hooks are only serviced while
                // their installing thread pumps messages -- this loop is the pump.
                while (engaged) {
                    int result = User32.INSTANCE.GetMessage(msg, null, 0, 0);
                    if (result <= 0) {
                        break; // WM_QUIT (uninstall) or pump error
                    }
                    User32.INSTANCE.TranslateMessage(msg);
                    User32.INSTANCE.DispatchMessage(msg);
                }
            } catch (Throwable t) {
                log("hook pump stopped: " + t.getMessage());
            } finally {
                try {
                    WinUser.HHOOK handle = hookHandle;
                    if (handle != null) {
                        User32.INSTANCE.UnhookWindowsHookEx(handle);
                    }
                } catch (Throwable ignored) {
                }
                for (WinNT.HANDLE h : winEventHooks) {
                    try {
                        User32.INSTANCE.UnhookWinEvent(h);
                    } catch (Throwable ignored) {
                    }
                }
                winEventHooks.clear();
                hookHandle = null;
                hookWinThreadId = 0;
            }
        };
        hookThread = new Thread(pump, "exam-input-guard-hook");
        hookThread.setDaemon(true);
        hookThread.start();
    }

    private static void installWinEventHooks() {
        int[][] ranges = {
                {EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND},
                {EVENT_SYSTEM_MINIMIZESTART, EVENT_SYSTEM_MINIMIZESTART},
                {EVENT_OBJECT_CLOAKED, EVENT_OBJECT_UNCLOAKED}};
        for (int[] r : ranges) {
            try {
                WinNT.HANDLE h = User32.INSTANCE.SetWinEventHook(r[0], r[1], null, winEventProc, 0, 0,
                        WINEVENT_OUTOFCONTEXT | (r[0] == EVENT_SYSTEM_FOREGROUND ? 0 : WINEVENT_SKIPOWNPROCESS));
                if (h != null) {
                    winEventHooks.add(h);
                }
            } catch (Throwable t) {
                log("WinEvent hook unavailable: " + t.getMessage());
            }
        }
        if (!winEventHooks.isEmpty()) {
            log("foreground event hook installed (instant reaction to app/desktop switches)");
        }
    }

    private static void uninstallHooks() {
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
        // hookProc / winEventProc stay referenced until the pump has unhooked them.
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

    // ------------------------------------------------- layer 3: foreground guard

    private static void startWatchdog() {
        if (watchdog != null) {
            return;
        }
        watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "exam-input-guard-watchdog");
            t.setDaemon(true);
            return t;
        });
        watchdog.scheduleWithFixedDelay(SystemInputGuard::watchdogTick,
                WATCHDOG_PERIOD_MS, WATCHDOG_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    private static void stopWatchdog() {
        ScheduledExecutorService w = watchdog;
        watchdog = null;
        tickPending.set(false);
        virtualDesktops = null; // bound to the old watchdog thread's COM apartment
        if (w != null) {
            w.shutdownNow();
        }
    }

    private static void resetEpisode() {
        reclaimTarget = null;
        reclaimAttempts = 0;
    }

    private static void watchdogTick() {
        try {
            if (!engaged) {
                return;
            }
            // Self-heal: if the hook thread died (message pump error, ...), reinstall it.
            Thread ht = hookThread;
            if (ht == null || !ht.isAlive()) {
                installHooks();
            }
            if (++tickCount % 8 == 0) {
                TouchpadGestureLock.reassert();
            }
            if (virtualDesktops == null) {
                virtualDesktops = new VirtualDesktops(); // created on this thread (COM apartment)
            }

            WinDef.HWND exam = findExamWindow();
            if (exam == null) {
                return;
            }
            WinDef.HWND fg = User32.INSTANCE.GetForegroundWindow();
            ForegroundPolicy.Facts facts = fg == null
                    ? new ForegroundPolicy.Facts(false, false, true, false, AppVerdict.UNKNOWN, false)
                    : factsFor(fg);
            ForegroundPolicy.Action action = ForegroundPolicy.decide(facts);

            // A virtual-desktop switch cloaks the exam window: always take it back.
            if (action != ForegroundPolicy.Action.OWN && isShellCloaked(exam)) {
                action = ForegroundPolicy.Action.RECLAIM;
            }

            switch (action) {
                case OWN -> {
                    resetEpisode();
                    ensureTopmost(exam);
                    restackAboveExam(exam);
                }
                case KEEP -> {
                    resetEpisode();
                    if (isIconic(exam)) {
                        User32.INSTANCE.ShowWindow(exam, SW_SHOWNOACTIVATE);
                    }
                    boolean appInFront = facts.childOfOwnProcess() || facts.recentStudentLaunch()
                            || facts.verdict() == AppVerdict.ALLOWED
                            || facts.verdict() == AppVerdict.NEEDS_URL_CHECK;
                    if (appInFront) {
                        letAppCoverExam(exam, rootOf(fg));
                    }
                    restackAboveExam(exam);
                }
                case RECLAIM -> {
                    if (fg != null && facts.verdict() == AppVerdict.NOT_ALLOWED && !fg.equals(reclaimTarget)) {
                        notifyBlocked(fg);   // once per attempt, not once per tick
                    }
                    reclaim(exam, fg);
                }
            }
        } catch (Throwable t) {
            // The watchdog must never die.
        }
    }

    /** Re-applies always-on-top natively when the exam window is in front but lost it. */
    private static void ensureTopmost(WinDef.HWND exam) {
        if (!isTopmost(exam)) {
            User32.INSTANCE.SetWindowPos(exam, HWND_TOPMOST, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
        }
    }

    /**
     * Allowed app in front: the exam window must not stay always-on-top over it.
     * Places the exam window directly under the allowed app instead.
     */
    private static void letAppCoverExam(WinDef.HWND exam, WinDef.HWND appRoot) {
        if (appRoot == null || !isTopmost(exam) || isTopmost(appRoot)) {
            return;
        }
        User32.INSTANCE.SetWindowPos(exam, HWND_NOTOPMOST, 0, 0, 0, 0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
        User32.INSTANCE.SetWindowPos(exam, appRoot, 0, 0, 0, 0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
    }

    /**
     * Pushes every disallowed window that sits above the exam window back under it.
     * Allowed apps, system UI and this app's windows are never moved.
     */
    private static void restackAboveExam(WinDef.HWND exam) {
        if (appJudge == null) {
            return; // no room rules known: keep the legacy behaviour
        }
        List<WinDef.HWND> above = new ArrayList<>();
        User32.INSTANCE.EnumWindows((hwnd, data) -> {
            if (hwnd.equals(exam)) {
                return false; // reached the exam window: everything below is fine
            }
            above.add(hwnd);
            return above.size() < 200;
        }, null);
        int pushed = 0;
        for (WinDef.HWND w : above) {
            try {
                if (!User32.INSTANCE.IsWindowVisible(w) || isIconic(w) || isCloaked(w) || isHung(w)) {
                    continue;
                }
                ForegroundPolicy.Facts f = factsFor(w);
                boolean explorerWindow = !f.ownProcess()
                        && "explorer".equals(normalizeProcess(procInfo(pidOf(w)).path()))
                        && "cabinetwclass".equals(className(w).toLowerCase(Locale.ROOT));
                if (ForegroundPolicy.pushBelowExam(f, explorerWindow)) {
                    User32.INSTANCE.SetWindowPos(w, exam, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE
                            | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_ASYNCWINDOWPOS);
                    pushed++;
                }
            } catch (Throwable ignored) {
            }
        }
        if (pushed > 0 && System.currentTimeMillis() - lastReclaimLogMs > 2000) {
            lastReclaimLogMs = System.currentTimeMillis();
            log(pushed + " non-allowed window(s) pushed back behind the exam window");
        }
    }

    /** Takes the foreground back for the exam window. No minimize/restore. */
    private static void reclaim(WinDef.HWND exam, WinDef.HWND fg) {
        long now = System.currentTimeMillis();
        if (fg == null ? reclaimTarget != null : !fg.equals(reclaimTarget)) {
            reclaimTarget = fg;
            reclaimAttempts = 0;
        }
        // Back off if a window keeps refusing (e.g. an elevated window): 1 try/second.
        if (reclaimAttempts >= 8 && now - lastReclaimMs < 1000) {
            return;
        }
        reclaimAttempts++;
        lastReclaimMs = now;
        if (now - lastReclaimLogMs > 2000) {
            lastReclaimLogMs = now;
            log("foreground left the exam (" + describe(fg) + ") -- exam window restored");
        }
        try {
            if (isIconic(exam)) {
                User32.INSTANCE.ShowWindow(exam, SW_RESTORE);
            }
            pullToCurrentDesktop(exam, fg);
            User32.INSTANCE.SetWindowPos(exam, HWND_TOPMOST, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW);
            if (reclaimAttempts <= 2) {
                // The ALT tap grants SetForegroundWindow rights; only the first tries,
                // so a stubborn app does not get a stream of ALT presses.
                tapAltKey();
            }
            User32.INSTANCE.SetForegroundWindow(exam);
            if (!exam.equals(User32.INSTANCE.GetForegroundWindow())) {
                forceForeground(exam, fg);
            }
        } catch (Throwable t) {
            log("foreground re-assert failed: " + t.getMessage());
        }
    }

    /** If the student swiped to another virtual desktop, bring the exam window along. */
    private static void pullToCurrentDesktop(WinDef.HWND exam, WinDef.HWND fg) {
        VirtualDesktops vd = virtualDesktops;
        if (vd == null || !Boolean.FALSE.equals(vd.isOnCurrentDesktop(exam))) {
            return;
        }
        Guid.GUID target = fg != null ? vd.desktopOf(fg) : null;
        if (target == null) {
            target = vd.currentDesktopId();
        }
        if (target != null && vd.move(exam, target)) {
            log("exam window moved onto the virtual desktop the student switched to");
        }
        // If the move failed, SetForegroundWindow below switches the desktop back instead.
    }

    /** Fallback when SetForegroundWindow is refused: borrow the foreground thread's input. */
    private static void forceForeground(WinDef.HWND exam, WinDef.HWND fg) {
        if (fg == null || isHung(fg)) {
            return;
        }
        int fgThread = User32.INSTANCE.GetWindowThreadProcessId(fg, new IntByReference());
        int me = Kernel32.INSTANCE.GetCurrentThreadId();
        if (fgThread == 0 || fgThread == me) {
            return;
        }
        WinDef.DWORD a = new WinDef.DWORD(me);
        WinDef.DWORD b = new WinDef.DWORD(fgThread);
        if (!User32.INSTANCE.AttachThreadInput(a, b, true)) {
            return;
        }
        try {
            User32.INSTANCE.BringWindowToTop(exam);
            User32.INSTANCE.SetForegroundWindow(exam);
        } finally {
            User32.INSTANCE.AttachThreadInput(a, b, false);
        }
    }

    private static void notifyBlocked(WinDef.HWND fg) {
        var listener = blockedListener;
        if (listener == null) {
            return;
        }
        try {
            listener.accept(activeProcessOf(fg));
        } catch (Throwable ignored) {
        }
    }

    private static ForegroundMonitor.ActiveProcess activeProcessOf(WinDef.HWND hwnd) {
        int pid = pidOf(hwnd);
        String path = procInfo(pid).path() == null ? "" : procInfo(pid).path();
        int sep = Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/'));
        String file = path.isEmpty() ? "unknown-" + pid + ".exe" : (sep >= 0 ? path.substring(sep + 1) : path);
        return new ForegroundMonitor.ActiveProcess(file, path, pid, windowText(hwnd), className(hwnd));
    }

    // ------------------------------------------------------------ facts

    private static ForegroundPolicy.Facts factsFor(WinDef.HWND hwnd) {
        int pid = pidOf(hwnd);
        if (pid == currentPid()) {
            return new ForegroundPolicy.Facts(true, false, false, false, AppVerdict.ALLOWED, false);
        }
        ProcInfo info = procInfo(pid);
        boolean child = childPids().contains((long) pid);
        String cls = className(hwnd);
        boolean shell = isShellProcessName(info.path()) || isShellWindowClass(cls);
        AppVerdict verdict = AppVerdict.UNKNOWN;
        AppJudge judge = appJudge;
        if (judge != null && !child) {
            try {
                AppVerdict v = judge.judge(activeProcessOf(hwnd));
                verdict = v == null ? AppVerdict.UNKNOWN : v;
            } catch (Throwable ignored) {
            }
        }
        boolean recent = ForegroundPolicy.isRecentLaunch(lastStudentLaunchMs, info.startMs(),
                System.currentTimeMillis());
        return new ForegroundPolicy.Facts(false, child, false, shell, verdict, recent);
    }

    private static ProcInfo procInfo(int pid) {
        long now = System.currentTimeMillis();
        ProcInfo cached = procCache.get(pid);
        if (cached != null && now - cached.readAt() < 10_000) {
            return cached;
        }
        String path = null;
        long start = 0;
        try {
            var handle = ProcessHandle.of(pid);
            if (handle.isPresent()) {
                var pi = handle.get().info();
                path = pi.command().orElse(null);
                start = pi.startInstant().map(java.time.Instant::toEpochMilli).orElse(0L);
            }
        } catch (Throwable ignored) {
        }
        if (procCache.size() > 500) {
            procCache.clear();
        }
        ProcInfo fresh = new ProcInfo(path, start, now);
        procCache.put(pid, fresh);
        return fresh;
    }

    /** Processes started by this app (the secured exam browser, launched apps ...). */
    private static Set<Long> childPids() {
        long now = System.currentTimeMillis();
        if (now - childPidsReadAt > 2000) {
            Set<Long> s = new HashSet<>();
            try {
                ProcessHandle.current().descendants().forEach(h -> s.add(h.pid()));
            } catch (Throwable ignored) {
            }
            childPids = s;
            childPidsReadAt = now;
        }
        return childPids;
    }

    // ------------------------------------------------------------ win32 helpers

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

    private static void loadNativeExtras() {
        if (nativeExtrasTried) {
            return;
        }
        nativeExtrasTried = true;
        try {
            user32Extra = Native.load("user32", User32Extra.class);
        } catch (Throwable ignored) {
        }
        try {
            dwm = Native.load("dwmapi", DwmApi.class);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isIconic(WinDef.HWND hwnd) {
        loadNativeExtras();
        try {
            return user32Extra != null && user32Extra.IsIconic(hwnd);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isHung(WinDef.HWND hwnd) {
        loadNativeExtras();
        try {
            return user32Extra != null && user32Extra.IsHungAppWindow(hwnd);
        } catch (Throwable t) {
            return false;
        }
    }

    private static int cloakedValue(WinDef.HWND hwnd) {
        loadNativeExtras();
        try {
            if (dwm == null) {
                return 0;
            }
            IntByReference v = new IntByReference();
            return dwm.DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED, v, 4) == 0 ? v.getValue() : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean isCloaked(WinDef.HWND hwnd) {
        return cloakedValue(hwnd) != 0;
    }

    /** DWM_CLOAKED_SHELL: the shell hid the window, e.g. it is on another virtual desktop. */
    private static boolean isShellCloaked(WinDef.HWND hwnd) {
        return (cloakedValue(hwnd) & 0x2) != 0;
    }

    private static boolean isTopmost(WinDef.HWND hwnd) {
        try {
            return (User32.INSTANCE.GetWindowLong(hwnd, GWL_EXSTYLE) & WS_EX_TOPMOST) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static WinDef.HWND rootOf(WinDef.HWND hwnd) {
        try {
            WinDef.HWND root = User32.INSTANCE.GetAncestor(hwnd, GA_ROOTOWNER);
            return root != null ? root : hwnd;
        } catch (Throwable t) {
            return hwnd;
        }
    }

    private static int pidOf(WinDef.HWND hwnd) {
        IntByReference pid = new IntByReference();
        User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
        return pid.getValue();
    }

    private static String className(WinDef.HWND hwnd) {
        try {
            char[] buf = new char[256];
            int len = User32.INSTANCE.GetClassName(hwnd, buf, 256);
            return new String(buf, 0, Math.max(0, len));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String windowText(WinDef.HWND hwnd) {
        try {
            char[] buf = new char[512];
            int len = User32.INSTANCE.GetWindowText(hwnd, buf, 512);
            return new String(buf, 0, Math.max(0, len));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String describe(WinDef.HWND hwnd) {
        if (hwnd == null) {
            return "empty desktop";
        }
        String name = normalizeProcess(procInfo(pidOf(hwnd)).path());
        return (name == null ? "unknown" : name) + " / " + className(hwnd);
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

    private static void log(String message) {
        System.err.println(LOG_PREFIX + message);
    }
}
