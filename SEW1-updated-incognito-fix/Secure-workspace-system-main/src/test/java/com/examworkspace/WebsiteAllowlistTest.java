package com.examworkspace;

import com.examworkspace.browser.BrowserProcesses;
import com.examworkspace.browser.UrlAllowlistPolicy;
import com.examworkspace.monitor.StudentRoomMonitor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the website-allowlist feature (real browser URL checking) and the
 * Windows pop-up/notification whitelist. Pure logic only -- runs on any OS.
 */
public class WebsiteAllowlistTest {

    // ── browser process recognition ─────────────────────────────────────────

    @Test
    void browserProcessesAreRecognised() {
        assertTrue(BrowserProcesses.isBrowser("chrome.exe"));
        assertTrue(BrowserProcesses.isBrowser("CHROME.EXE"));
        assertTrue(BrowserProcesses.isBrowser("msedge.exe"));
        assertTrue(BrowserProcesses.isBrowser("firefox.exe"));
        assertTrue(BrowserProcesses.isBrowser("brave.exe"));
        assertTrue(BrowserProcesses.isBrowser("opera.exe"));
        assertTrue(BrowserProcesses.isBrowser("vivaldi.exe"));
        assertTrue(BrowserProcesses.isBrowser("chrome"));
    }

    @Test
    void nonBrowserProcessesAreNotBrowsers() {
        assertFalse(BrowserProcesses.isBrowser("notepad.exe"));
        assertFalse(BrowserProcesses.isBrowser("explorer.exe"));
        assertFalse(BrowserProcesses.isBrowser("cmd.exe"));
        assertFalse(BrowserProcesses.isBrowser(""));
        assertFalse(BrowserProcesses.isBrowser(null));
        assertFalse(BrowserProcesses.isBrowser("chromeupdater.exe"));
    }

    // ── internal pages are idle, never violations ────────────────────────────

    @Test
    void internalPagesAreDetected() {
        assertTrue(BrowserProcesses.isInternalUrl("chrome://new-tab-page"));
        assertTrue(BrowserProcesses.isInternalUrl("edge://newtab"));
        assertTrue(BrowserProcesses.isInternalUrl("about:blank"));
        assertTrue(BrowserProcesses.isInternalUrl("brave://settings"));
        assertTrue(BrowserProcesses.isInternalUrl("chrome://version/"));
    }

    @Test
    void realWebsitesAreNotInternal() {
        assertFalse(BrowserProcesses.isInternalUrl("https://exam.school.edu/quiz"));
        assertFalse(BrowserProcesses.isInternalUrl("http://localhost:8080/test"));
        assertFalse(BrowserProcesses.isInternalUrl(""));
        assertFalse(BrowserProcesses.isInternalUrl(null));
    }

    // ── URL plausibility (what the address bar reports) ──────────────────────

    @Test
    void looksLikeUrlAcceptsAddressBarFormats() {
        assertTrue(BrowserProcesses.looksLikeUrl("https://exam.school.edu/quiz"));
        assertTrue(BrowserProcesses.looksLikeUrl("exam.school.edu/quiz"));
        assertTrue(BrowserProcesses.looksLikeUrl("www.wikipedia.org"));
        assertTrue(BrowserProcesses.looksLikeUrl("http://192.168.1.10/exam"));
    }

    @Test
    void looksLikeUrlRejectsNonUrls() {
        assertFalse(BrowserProcesses.looksLikeUrl("how to solve integrals"));
        assertFalse(BrowserProcesses.looksLikeUrl(""));
        assertFalse(BrowserProcesses.looksLikeUrl(null));
        assertFalse(BrowserProcesses.looksLikeUrl("two words . here"));
    }

    @Test
    void schemeIsAddedWhenMissing() {
        assertEquals("https://exam.school.edu/quiz", BrowserProcesses.withScheme("exam.school.edu/quiz"));
        assertEquals("http://a.b", BrowserProcesses.withScheme("http://a.b"));
        assertEquals("", BrowserProcesses.withScheme("  "));
    }

    // ── friendly teacher input maps onto the rule engine ─────────────────────

    @Test
    void socrativeDomainAndSubdomainsAndQuizAllowed() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("socrative.com");
        assertEquals(1, rules.size());
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true, rules);
        assertTrue(UrlAllowlistPolicy.isAllowed("https://socrative.com", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://www.socrative.com", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://socrative.com/login", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://b.socrative.com/login/student/", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://b.socrative.com/student/#quiz", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://b.socrative.com/#/login/student", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://teacher.socrative.com/", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://evil-socrative.com", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://socrative.com.attacker.com", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://youtube.com", policy));
    }

    @Test
    void socrativeWithWwwAllowsSubdomains() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("www.socrative.com");
        assertEquals(1, rules.size());
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true, rules);
        assertTrue(UrlAllowlistPolicy.isAllowed("https://socrative.com", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://b.socrative.com/login/student/", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://b.socrative.com/student/#quiz", policy));
    }

    @Test
    void friendlyBareDomainAllowsSiteAndSubdomains() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("exam.school.edu");
        assertEquals(1, rules.size());
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, false, true, rules);
        assertTrue(UrlAllowlistPolicy.isAllowed("https://exam.school.edu/anything", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("http://exam.school.edu", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://www.exam.school.edu/", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://youtube.com", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://exam.school.edu.evil.com/", policy));
    }

    @Test
    void friendlyFullUrlAllowsOnlyThatSection() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("https://docs.google.com/forms");
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true, rules);
        assertTrue(UrlAllowlistPolicy.isAllowed("https://docs.google.com/forms/d/e/1FAIpQL/viewform", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://docs.google.com/spreadsheets", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://mail.google.com/forms", policy));
    }

    @Test
    void friendlyListIgnoresCommentsAndJunk() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("""
                # maths exam sites
                exam.school.edu

                not a domain
                docs.google.com/forms
                """);
        assertEquals(2, rules.size());
    }

    @Test
    void legacyPipeLinesStillParse() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly(
                "HOST|wikipedia.org|https|true|false");
        assertEquals(1, rules.size());
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true, rules);
        assertTrue(UrlAllowlistPolicy.isAllowed("https://en.wikipedia.org/wiki/Exam", policy));
    }

    @Test
    void savedFriendlyPolicySurvivesStorageRoundTrip() {
        List<UrlAllowlistPolicy.Rule> rules = UrlAllowlistPolicy.parseFriendly("""
                exam.school.edu
                https://docs.google.com/forms
                """);
        UrlAllowlistPolicy saved = new UrlAllowlistPolicy(true, true, true, rules);
        UrlAllowlistPolicy reloaded = UrlAllowlistPolicy.parse(saved.serialize());
        assertTrue(UrlAllowlistPolicy.isAllowed("https://exam.school.edu/quiz", reloaded));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://docs.google.com/forms/d/e/1/viewform", reloaded));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://youtube.com/watch?v=x", reloaded));
    }

    // ── Windows pop-ups and notifications must never be violations ───────────

    @Test
    void shellSurfacesAreNeverViolations() {
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("explorer.exe", "c:\\windows\\explorer.exe", "Program Manager"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("ShellExperienceHost.exe",
                "c:\\windows\\SystemApps\\...\\ShellExperienceHost.exe", "New notification"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("SearchHost.exe",
                "c:\\windows\\SystemApps\\...\\SearchHost.exe", "Search"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("RuntimeBroker.exe",
                "c:\\windows\\System32\\RuntimeBroker.exe", "Microsoft Windows"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("msedgewebview2.exe",
                "c:\\program files (x86)\\microsoft\\edgewebview\\...\\msedgewebview2.exe", "Widgets"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("WidgetBoard.exe",
                "c:\\windows\\...\\WidgetBoard.exe", "Widgets"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("GameBar.exe",
                "c:\\program files\\windows apps\\...\\gamebar.exe", "Xbox Game Bar"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert("OneDrive.exe",
                "c:\\users\\me\\appdata\\local\\microsoft\\onedrive\\onedrive.exe", "OneDrive"));
    }

    @Test
    void taskbarAndToastWindowClassesAreNeverViolations() {
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert(
                "explorer.exe", "c:\\windows\\explorer.exe", "", "Shell_TrayWnd"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert(
                "someapp.exe", "c:\\apps\\someapp.exe", "", "WorkerW"));
        // UWP shell surface with a blank or alert-like title
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert(
                "WeirdHost.exe", "c:\\apps\\weirdhost.exe", "", "Windows.UI.Core.CoreWindow"));
        assertTrue(StudentRoomMonitor.isSystemUiOrAlert(
                "WeirdHost.exe", "c:\\apps\\weirdhost.exe", "New notification", "Windows.UI.Core.CoreWindow"));
    }

    @Test
    void realUwpAppOnCoreWindowIsStillChecked() {
        // A CoreWindow titled like a real app must NOT be whitelisted by class alone.
        assertFalse(StudentRoomMonitor.isSystemUiOrAlert(
                "someapp.exe", "c:\\apps\\someapp.exe", "Calculator", "Windows.UI.Core.CoreWindow"));
    }

    @Test
    void systemAlertTitlesAreRecognised() {
        assertTrue(StudentRoomMonitor.isSystemAlertTitle("New notification"));
        assertTrue(StudentRoomMonitor.isSystemAlertTitle("Low battery (15%)"));
        assertTrue(StudentRoomMonitor.isSystemAlertTitle("Windows Update available"));
        assertTrue(StudentRoomMonitor.isSystemAlertTitle("Quick settings"));
        assertTrue(StudentRoomMonitor.isSystemAlertTitle("Safely Remove Hardware"));
        assertFalse(StudentRoomMonitor.isSystemAlertTitle("Mathematics Final Exam"));
        assertFalse(StudentRoomMonitor.isSystemAlertTitle(""));
    }

    @Test
    void ordinaryAppsAreStillNotWhitelisted() {
        // A game, a chat app, a video player -- still violations when not allowed.
        assertFalse(StudentRoomMonitor.isSystemUiOrAlert(
                "steam.exe", "c:\\program files (x86)\\steam\\steam.exe", "Steam"));
        assertFalse(StudentRoomMonitor.isSystemUiOrAlert(
                "vlc.exe", "c:\\program files\\videolan\\vlc.exe", "VLC media player"));
        assertFalse(StudentRoomMonitor.isSystemUiOrAlert(
                "chrome.exe", "c:\\program files\\google\\chrome\\application\\chrome.exe", "New Tab - Google Chrome"));
    }
}
