package com.examworkspace.browser;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the static contract of the exam-time extension lockdown (registry
 * layout, marker value, repair safety guarantees) and that engage/release are
 * safe no-ops where the registry is unavailable. The actual HKCU writes can only
 * be exercised on Windows; everything here runs on any OS.
 */
class BrowserExtensionLockdownTest {

    @Test
    void policyLayoutCoversChromiumFamily() {
        Map<String, String> roots = BrowserExtensionLockdown.BROWSER_POLICY_ROOTS;
        assertEquals("Google Chrome", roots.get("Software\\Policies\\Google\\Chrome"));
        assertEquals("Microsoft Edge", roots.get("Software\\Policies\\Microsoft\\Edge"));
        assertEquals("Chromium", roots.get("Software\\Policies\\Chromium"));
        assertEquals("Brave", roots.get("Software\\Policies\\BraveSoftware\\Brave"));
        assertEquals("Vivaldi", roots.get("Software\\Policies\\Vivaldi"));
        assertEquals("Opera", roots.get("Software\\Policies\\Opera Software\\Opera"));
        assertEquals(6, roots.size());
    }

    @Test
    void everyBlocklistPathIsTheBrowserPolicyKeyPlusTheBlocklistSubkey() {
        for (String root : BrowserExtensionLockdown.BROWSER_POLICY_ROOTS.keySet()) {
            String expected = root + "\\" + BrowserExtensionLockdown.BLOCKLIST_SUBKEY;
            assertEquals("ExtensionInstallBlocklist", BrowserExtensionLockdown.BLOCKLIST_SUBKEY);
            assertTrue(expected.endsWith("\\ExtensionInstallBlocklist"), expected);
        }
    }

    @Test
    void markerValueAndBlockAllContract() {
        // the marker must never collide with the 1..n values an IT admin would use
        assertNotEquals("1", BrowserExtensionLockdown.MARKER_VALUE);
        assertTrue(Integer.parseInt(BrowserExtensionLockdown.MARKER_VALUE) > 100);
        assertEquals("*", BrowserExtensionLockdown.BLOCK_ALL);
    }

    @Test
    void engageAndReleaseAreIdempotentAndNeverThrow() {
        assertDoesNotThrow(() -> {
            BrowserExtensionLockdown.engage();
            BrowserExtensionLockdown.engage();      // second call is a no-op
            BrowserExtensionLockdown.release();
            BrowserExtensionLockdown.release();     // release without engage is safe
            BrowserExtensionLockdown.engage();      // leave-rejoin cycle
            BrowserExtensionLockdown.release();
        });
    }

    @Test
    void dedicatedExamProfileIsCreatedAndStable() throws Exception {
        Path first = ManagedChromeLauncher.dedicatedExamProfile();
        Path second = ManagedChromeLauncher.dedicatedExamProfile();
        assertTrue(Files.isDirectory(first));
        assertEquals(first, second, "the exam profile must be the same across launches");
        assertTrue(first.getFileName().toString().contains("exam-browser-profile"));
        assertTrue(first.toString().contains("ExamWorkspace"));
    }

    @Test
    void launcherStillResolvesAnExecutableName() {
        assertNotNull(ManagedChromeLauncher.resolveChromeExecutable());
        assertFalse(ManagedChromeLauncher.resolveChromeExecutable().isBlank());
    }
}
