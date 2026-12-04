package com.examworkspace.monitor;

/**
 * Quiet, side-effect-free answer to "may this window be in front of the exam?".
 * Produced by {@link StudentRoomMonitor#verdictFor(ForegroundMonitor.ActiveProcess)}
 * and consumed by {@code SystemInputGuard}, so the guard and the violation monitor
 * always share one definition of an allowed app.
 */
public enum AppVerdict {
    /** This workspace itself, or an app / process name the teacher allowed. */
    ALLOWED,
    /** Windows system UI or an alert (Wi-Fi, battery, UAC, toasts ...). Never fought. */
    SYSTEM_NEUTRAL,
    /** A browser while the website allowlist is on: the monitor judges the page. */
    NEEDS_URL_CHECK,
    /** Not on the room's allowed list. */
    NOT_ALLOWED,
    /** The allowed list is not loaded yet -- behave like the old guard (do nothing). */
    UNKNOWN
}
