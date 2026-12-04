package com.examworkspace.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the exam-lockdown system input guard.
 *
 * <p>The key-block decision and the shell-surface classification are pure logic and
 * run on every OS. The engage()/release() lifecycle is exercised as a no-op-safety
 * test: on Windows it installs/removes real native resources, everywhere else it must
 * degrade to a silent no-op without throwing or leaking threads (same contract as
 * ForegroundMonitor's Windows-only native code).</p>
 */
class SystemInputGuardTest {

    private static final int LLKHF_ALTDOWN = SystemInputGuard.LLKHF_ALTDOWN;
    private static final int LLKHF_UP = SystemInputGuard.LLKHF_UP;

    private static final int VK_TAB = 0x09;
    private static final int VK_ESCAPE = 0x1B;
    private static final int VK_SPACE = 0x20;
    private static final int VK_F4 = 0x73;
    private static final int VK_LWIN = 0x5B;
    private static final int VK_RWIN = 0x5C;

    private void assertBlocked(int vkCode, int flags, boolean ctrlDown) {
        assertTrue(SystemInputGuard.shouldBlockKey(vkCode, flags, ctrlDown),
                () -> String.format("vk=0x%02X flags=0x%02X ctrl=%s must be blocked", vkCode, flags, ctrlDown));
    }

    private void assertAllowed(int vkCode, int flags, boolean ctrlDown) {
        assertFalse(SystemInputGuard.shouldBlockKey(vkCode, flags, ctrlDown),
                () -> String.format("vk=0x%02X flags=0x%02X ctrl=%s must stay allowed", vkCode, flags, ctrlDown));
    }

    @Test
    void windowsKeysAreAlwaysBlocked() {
        // press and release, left and right -- this kills the Start menu and every
        // Win+X combination at the source
        assertBlocked(VK_LWIN, 0, false);
        assertBlocked(VK_RWIN, 0, false);
        assertBlocked(VK_LWIN, LLKHF_UP, false);
        assertBlocked(VK_RWIN, LLKHF_UP, false);
        // even when some other modifier is also held (Win+Shift+S etc.)
        assertBlocked(VK_LWIN, LLKHF_ALTDOWN, true);
    }

    @Test
    void normalTypingAndShortcutsAreNeverBlocked() {
        // letters and digits for the answer sheet
        assertAllowed('A', 0, false);
        assertAllowed('A', LLKHF_UP, false);
        assertAllowed('9', 0, false);
        // plain space, tab, escape and F4 without their dangerous modifiers
        assertAllowed(VK_SPACE, 0, false);
        assertAllowed(VK_TAB, 0, false);
        assertAllowed(VK_ESCAPE, 0, false);
        assertAllowed(VK_F4, 0, false);
        // modifiers themselves
        assertAllowed(0xA0, 0, false); // VK_LSHIFT
        assertAllowed(0x11, 0, false); // VK_CONTROL
        assertAllowed(0x12, 0, false); // VK_MENU (ALT) -- our own watchdog also taps ALT
        // copy/paste, arrows, F5 refresh in the editor
        assertAllowed('C', 0, true);
        assertAllowed('V', 0, true);
        assertAllowed(0x25, 0, false); // VK_LEFT
        assertAllowed(0x27, 0, false); // VK_RIGHT
        assertAllowed(0x74, 0, false); // VK_F5
        // a blocked key releasing must not matter (blocked both ways, allowed keys too)
        assertAllowed(VK_SPACE, LLKHF_UP, false);
    }

    @Test
    void systemSwitchCombinationsAreBlocked() {
        assertBlocked(VK_TAB, LLKHF_ALTDOWN, false);   // Alt+Tab
        assertBlocked(VK_ESCAPE, LLKHF_ALTDOWN, false); // Alt+Esc
        assertBlocked(VK_F4, LLKHF_ALTDOWN, false);     // Alt+F4
        assertBlocked(VK_SPACE, LLKHF_ALTDOWN, false);  // Alt+Space (window system menu)
        assertBlocked(VK_ESCAPE, 0, true);              // Ctrl+Esc (opens Start menu)
        assertBlocked(VK_ESCAPE, 0, true);              // Ctrl+Shift+Esc (Task Manager; ctrl is enough here)
        // Shift+Esc alone is not a system combination
        assertAllowed(VK_ESCAPE, 0, false);
    }

    @Test
    void shellProcessesAreClassifiedButRealAppsAreNot() {
        assertTrue(SystemInputGuard.isShellProcessName("explorer.exe"));
        assertTrue(SystemInputGuard.isShellProcessName("StartMenuExperienceHost.exe"));
        assertTrue(SystemInputGuard.isShellProcessName("ShellExperienceHost.exe"));
        assertTrue(SystemInputGuard.isShellProcessName("SearchHost.exe"));
        assertTrue(SystemInputGuard.isShellProcessName("RuntimeBroker.exe"));
        assertTrue(SystemInputGuard.isShellProcessName("TextInputHost.exe"));
        // normalization: full paths, mixed case, no extension
        assertTrue(SystemInputGuard.isShellProcessName("C:\\Windows\\explorer.EXE"));
        assertTrue(SystemInputGuard.isShellProcessName("explorer"));

        assertFalse(SystemInputGuard.isShellProcessName("chrome.exe"));
        assertFalse(SystemInputGuard.isShellProcessName("calc.exe"));
        assertFalse(SystemInputGuard.isShellProcessName("Code.exe"));
        assertFalse(SystemInputGuard.isShellProcessName("C:\\Windows\\System32\\cmd.exe"));
        assertFalse(SystemInputGuard.isShellProcessName(""));
        assertFalse(SystemInputGuard.isShellProcessName(null));
    }

    @Test
    void shellWindowClassesAreClassifiedButRealAppClassesAreNot() {
        assertTrue(SystemInputGuard.isShellWindowClass("Progman"));
        assertTrue(SystemInputGuard.isShellWindowClass("WorkerW"));
        assertTrue(SystemInputGuard.isShellWindowClass("Shell_TrayWnd"));
        assertTrue(SystemInputGuard.isShellWindowClass("XamlExplorerHostIslandWindow")); // Win11 Task View
        assertTrue(SystemInputGuard.isShellWindowClass("MultitaskingViewFrame"));        // Win10 Task View
        assertTrue(SystemInputGuard.isShellWindowClass("Windows.UI.Composition"));       // Win11 Start menu
        assertTrue(SystemInputGuard.isShellWindowClass("windows.ui.core.corewindow"));   // Win10 shell flyouts

        assertFalse(SystemInputGuard.isShellWindowClass("Chrome_WidgetWin_1"));
        assertFalse(SystemInputGuard.isShellWindowClass("ApplicationFrameWindow")); // real UWP app window
        assertFalse(SystemInputGuard.isShellWindowClass(""));
        assertFalse(SystemInputGuard.isShellWindowClass(null));
    }

    @Test
    void engageAndReleaseAreIdempotentAndSideEffectFree() {
        try {
            SystemInputGuard.engage();
            SystemInputGuard.engage(); // second call must be a no-op, not a second hook
            assertTrue(SystemInputGuard.isEngaged());
        } finally {
            SystemInputGuard.release();
            SystemInputGuard.release(); // second call must be a no-op
        }
        assertFalse(SystemInputGuard.isEngaged());

        // engage -> release -> engage -> release cycles (student leaves and rejoins a room)
        assertDoesNotThrow(() -> {
            SystemInputGuard.engage();
            SystemInputGuard.release();
            SystemInputGuard.engage();
            SystemInputGuard.release();
        });
        assertFalse(SystemInputGuard.isEngaged());
    }

    @Test
    void blockDecisionTableMatchesWindowsKioskExpectations() {
        // spot-check the exact blocking table on a few representative events
        int[][] blocked = {
                {VK_LWIN, 0}, {VK_RWIN, 0}, {VK_TAB, LLKHF_ALTDOWN},
                {VK_ESCAPE, LLKHF_ALTDOWN}, {VK_F4, LLKHF_ALTDOWN},
        };
        for (int[] row : blocked) {
            assertTrue(SystemInputGuard.shouldBlockKey(row[0], row[1], false));
        }
        int[][] allowed = {
                {'A', 0}, {VK_SPACE, 0}, {VK_TAB, 0}, {VK_ESCAPE, 0}, {VK_F4, 0},
        };
        for (int[] row : allowed) {
            assertFalse(SystemInputGuard.shouldBlockKey(row[0], row[1], false));
        }
        assertEquals(0x20, LLKHF_ALTDOWN);
        assertEquals(0x80, LLKHF_UP);
    }
}
