package com.examworkspace.ui;

import com.examworkspace.monitor.AppVerdict;
import org.junit.jupiter.api.Test;

import static com.examworkspace.ui.ForegroundPolicy.Action.KEEP;
import static com.examworkspace.ui.ForegroundPolicy.Action.OWN;
import static com.examworkspace.ui.ForegroundPolicy.Action.RECLAIM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForegroundPolicyTest {

    private static ForegroundPolicy.Facts app(AppVerdict v) {
        return new ForegroundPolicy.Facts(false, false, false, false, v, false);
    }

    @Test
    void emptyDesktopAndShellSurfacesAreReclaimed() {
        assertEquals(RECLAIM, ForegroundPolicy.decide(
                new ForegroundPolicy.Facts(false, false, true, false, AppVerdict.UNKNOWN, false)));
        assertEquals(RECLAIM, ForegroundPolicy.decide(
                new ForegroundPolicy.Facts(false, false, false, true, AppVerdict.SYSTEM_NEUTRAL, false)));
    }

    @Test
    void ownWindowIsOwn() {
        assertEquals(OWN, ForegroundPolicy.decide(
                new ForegroundPolicy.Facts(true, false, false, false, AppVerdict.ALLOWED, false)));
    }

    @Test
    void allowedAppsSystemUiAndBrowsersStayInFront() {
        assertEquals(KEEP, ForegroundPolicy.decide(app(AppVerdict.ALLOWED)));
        assertEquals(KEEP, ForegroundPolicy.decide(app(AppVerdict.SYSTEM_NEUTRAL)));
        assertEquals(KEEP, ForegroundPolicy.decide(app(AppVerdict.NEEDS_URL_CHECK)));
        assertEquals(KEEP, ForegroundPolicy.decide(app(AppVerdict.UNKNOWN)));
        assertEquals(KEEP, ForegroundPolicy.decide(
                new ForegroundPolicy.Facts(false, true, false, false, AppVerdict.NOT_ALLOWED, false)));
    }

    @Test
    void disallowedAppIsReclaimedUnlessJustLaunched() {
        assertEquals(RECLAIM, ForegroundPolicy.decide(app(AppVerdict.NOT_ALLOWED)));
        assertEquals(KEEP, ForegroundPolicy.decide(
                new ForegroundPolicy.Facts(false, false, false, false, AppVerdict.NOT_ALLOWED, true)));
    }

    @Test
    void onlyDisallowedWindowsArePushedBehindTheExam() {
        assertTrue(ForegroundPolicy.pushBelowExam(app(AppVerdict.NOT_ALLOWED), false));
        assertTrue(ForegroundPolicy.pushBelowExam(app(AppVerdict.SYSTEM_NEUTRAL), true));
        assertFalse(ForegroundPolicy.pushBelowExam(app(AppVerdict.ALLOWED), false));
        assertFalse(ForegroundPolicy.pushBelowExam(app(AppVerdict.SYSTEM_NEUTRAL), false));
        assertFalse(ForegroundPolicy.pushBelowExam(app(AppVerdict.NEEDS_URL_CHECK), false));
        assertFalse(ForegroundPolicy.pushBelowExam(app(AppVerdict.UNKNOWN), false));
        assertFalse(ForegroundPolicy.pushBelowExam(
                new ForegroundPolicy.Facts(true, false, false, false, AppVerdict.ALLOWED, false), true));
        assertFalse(ForegroundPolicy.pushBelowExam(
                new ForegroundPolicy.Facts(false, true, false, false, AppVerdict.NOT_ALLOWED, false), false));
        assertFalse(ForegroundPolicy.pushBelowExam(
                new ForegroundPolicy.Facts(false, false, false, false, AppVerdict.NOT_ALLOWED, true), false));
    }

    @Test
    void recentLaunchWindow() {
        long click = 1_000_000;
        assertTrue(ForegroundPolicy.isRecentLaunch(click, click + 500, click + 2_000));
        assertTrue(ForegroundPolicy.isRecentLaunch(click, click - 2_000, click + 2_000));
        assertFalse(ForegroundPolicy.isRecentLaunch(click, click - 60_000, click + 2_000)); // old process
        assertFalse(ForegroundPolicy.isRecentLaunch(click, click + 500, click + 31_000));   // grace over
        assertFalse(ForegroundPolicy.isRecentLaunch(0, click, click));
    }
}
