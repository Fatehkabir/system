package com.examworkspace.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BlockedAttemptCounterTest {

    private StudentRoomMonitor monitor() {
        return new StudentRoomMonitor(1L, null, "Test", m -> { }, m -> { }, m -> { });
    }

    @Test
    void countsAttemptsInsideWindowPerApp() {
        StudentRoomMonitor m = monitor();
        assertEquals(1, m.recordBlockedAttempt("notepad.exe|", 0));
        assertEquals(2, m.recordBlockedAttempt("notepad.exe|", 10_000));
        assertEquals(1, m.recordBlockedAttempt("cmd.exe|", 10_000));
        assertEquals(3, m.recordBlockedAttempt("notepad.exe|", 20_000));
    }

    @Test
    void oldAttemptsExpire() {
        StudentRoomMonitor m = monitor();
        m.recordBlockedAttempt("notepad.exe|", 0);
        m.recordBlockedAttempt("notepad.exe|", 1_000);
        assertEquals(1, m.recordBlockedAttempt("notepad.exe|", 1_000 + StudentRoomMonitor.BLOCKED_WINDOW_MS + 1));
    }
}
