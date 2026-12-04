package com.examworkspace.ui;

import com.examworkspace.monitor.AppVerdict;

/**
 * Pure decision rules of the exam foreground guard. No Win32 calls here, so the
 * rules are unit-tested on any OS.
 */
final class ForegroundPolicy {

    /** What the guard does about the window that currently has the foreground. */
    enum Action {
        /** The exam window (or another window of this app) is in front. */
        OWN,
        /** A legitimate window (allowed app, system UI ...) is in front: leave it. */
        KEEP,
        /** A shell surface, empty desktop or disallowed app: bring the exam back now. */
        RECLAIM
    }

    /**
     * Facts about one top-level window, gathered by the guard.
     *
     * @param ownProcess          window belongs to this JVM
     * @param childOfOwnProcess   window belongs to a process this app started (exam browser ...)
     * @param noWindow            no foreground window at all (bare / empty virtual desktop)
     * @param shellSurface        Start, Task View, desktop, taskbar, File Explorer ...
     * @param verdict             the room's allowed-list verdict
     * @param recentStudentLaunch process started right after the student launched an app
     */
    record Facts(boolean ownProcess, boolean childOfOwnProcess, boolean noWindow, boolean shellSurface,
                 AppVerdict verdict, boolean recentStudentLaunch) {
    }

    private ForegroundPolicy() {
    }

    /** Decision for the window that holds the foreground. */
    static Action decide(Facts f) {
        if (f.noWindow()) {
            return Action.RECLAIM;              // empty virtual desktop / show desktop
        }
        if (f.ownProcess()) {
            return Action.OWN;
        }
        if (f.childOfOwnProcess()) {
            return Action.KEEP;                 // exam browser opened from the room
        }
        if (f.shellSurface()) {
            return Action.RECLAIM;              // Start, Task View, desktop, Explorer
        }
        AppVerdict v = f.verdict() == null ? AppVerdict.UNKNOWN : f.verdict();
        return switch (v) {
            case ALLOWED, SYSTEM_NEUTRAL, NEEDS_URL_CHECK, UNKNOWN -> Action.KEEP;
            case NOT_ALLOWED -> f.recentStudentLaunch() ? Action.KEEP : Action.RECLAIM;
        };
    }

    /**
     * Whether a window that is stacked ABOVE the exam window must be pushed back
     * under it. Only clearly disallowed windows are moved: allowed apps, system UI,
     * browsers under the URL check and everything of this app stay where they are.
     *
     * @param explorerFileWindow a File Explorer folder window (CabinetWClass)
     */
    static boolean pushBelowExam(Facts f, boolean explorerFileWindow) {
        if (f.ownProcess() || f.childOfOwnProcess() || f.noWindow()) {
            return false;
        }
        if (explorerFileWindow) {
            return true;
        }
        return f.verdict() == AppVerdict.NOT_ALLOWED && !f.recentStudentLaunch();
    }

    /** Grace window for apps the student just launched from the room (splash / launcher exes). */
    static final long LAUNCH_GRACE_MS = 30_000;

    /**
     * Whether a process counts as "just launched by the student": it started no
     * earlier than 3 s before the last launch click and that click is recent.
     */
    static boolean isRecentLaunch(long lastLaunchMs, long processStartMs, long nowMs) {
        if (lastLaunchMs <= 0 || processStartMs <= 0) {
            return false;
        }
        return nowMs - lastLaunchMs <= LAUNCH_GRACE_MS && processStartMs >= lastLaunchMs - 3_000;
    }
}
