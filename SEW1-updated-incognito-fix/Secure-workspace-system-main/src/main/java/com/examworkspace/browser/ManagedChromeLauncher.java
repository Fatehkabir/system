package com.examworkspace.browser;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.UUID;

public final class ManagedChromeLauncher {

    public record ChromeInstance(Process process, int debuggingPort, Path userDataDir) {
    }

    private ManagedChromeLauncher() {
    }

    public static ChromeInstance launchDedicatedSession(Path userDataDir) throws IOException {
        Path resolvedDir = userDataDir == null
                ? Files.createTempDirectory("examworkspace-chrome-")
                : userDataDir;
        Files.createDirectories(resolvedDir);

        int port = findFreePort();
        List<String> command = new ArrayList<>();
        command.add(resolveChromeExecutable());
        command.add("--user-data-dir=" + resolvedDir.toAbsolutePath());
        command.add("--remote-debugging-port=" + port);
        command.add("--no-first-run");
        command.add("--disable-background-networking");
        command.add("--disable-extensions");
        command.add("--new-window");
        command.add("about:blank");

        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();

        return new ChromeInstance(process, port, resolvedDir);
    }

    /**
     * Stable per-machine profile directory used for every managed exam browsing
     * session, e.g. {@code %LOCALAPPDATA%\ExamWorkspace\exam-browser-profile}.
     *
     * <p>Launching the exam browser against this <i>dedicated</i> profile (instead
     * of the student's default one) is what makes the hardened flags effective:
     * Chromium keeps one browser process alive per user-data-dir, and a second
     * start only <i>forwards</i> its command line to that process. Against the
     * default profile -- i.e. when the student's own Chrome/Edge is already
     * running -- {@code --disable-extensions} and the AI {@code --disable-features}
     * list are silently swallowed by the running instance, and the student's
     * extension set (including any "Allow in incognito" AI sidebar) stays active.
     * A dedicated dir always belongs to a process this app started, so the flags
     * are really in force, and the profile itself contains no extensions at all.</p>
     *
     * <p>The dir is reused across clicks so several allowed URLs share one browser
     * process instead of spawning one process per click.</p>
     */
    public static Path dedicatedExamProfile() throws IOException {
        String base = System.getenv("LOCALAPPDATA");
        Path root = (base == null || base.isBlank())
                ? Path.of(System.getProperty("java.io.tmpdir"), "ExamWorkspace")
                : Path.of(base, "ExamWorkspace");
        Path profile = root.resolve("exam-browser-profile");
        Files.createDirectories(profile);
        return profile;
    }

    /**
     * Launches a browser window hardened against AI sidebars and extensions for safe exam browsing.
     * Disables extensions (ChatGPT, Sider, etc.) and built-in AI panels (Chrome Gemini, Edge Copilot).
     *
     * <p>Three independent defenses work together here:</p>
     * <ol>
     *   <li>the window is Incognito / InPrivate (default-off for extensions),</li>
     *   <li>the browser process starts with {@code --disable-extensions} and the AI
     *       feature flags <i>actually applied</i>, because the dedicated exam profile
     *       guarantees a fresh process owned by this launch (see
     *       {@link #dedicatedExamProfile()}),</li>
     *   <li>the profile contains no extensions, so there is nothing the student
     *       could switch to "Allow in incognito".</li>
     * </ol>
     * Browser-side, {@link BrowserExtensionLockdown} additionally disables every
     * extension machine-wide while the exam runs.</p>
     */
    public static boolean openSecureExamUrl(String url) {
        String exe = resolveChromeExecutable();
        if (exe == null || exe.isBlank()) {
            return false;
        }
        try {
            Path profile = dedicatedExamProfile();
            List<String> command = new ArrayList<>();
            command.add(exe);
            command.add("--user-data-dir=" + profile.toAbsolutePath());
            command.add("--new-window");
            if (exe.toLowerCase(Locale.ROOT).contains("msedge")) {
                command.add("--inprivate");
                command.add("--disable-extensions");
                command.add("--disable-features=msEdgeSidebarSupport,msHubCopilot,msHub,msEdgeCopilot");
            } else {
                command.add("--incognito");
                command.add("--disable-extensions");
                command.add("--disable-plugins");
                command.add("--disable-component-extensions-with-background-pages");
                command.add("--disable-features=SidePanelCompanion,GeminiInChrome,ContextualSearch,OptimizationGuideModelDownloading,AiDataAnalysis,Compose,TabSearch");
            }
            command.add("--no-first-run");
            command.add("--no-default-browser-check");
            command.add(url);

            new ProcessBuilder(command).start();
            return true;
        } catch (Exception ex) {
            System.err.println("[ManagedChromeLauncher] Could not launch hardened browser: " + ex.getMessage());
            return false;
        }
    }

    public static String readDevToolsActivePort(Path userDataDir) {
        if (userDataDir == null) {
            return null;
        }
        Path portFile = userDataDir.resolve("DevToolsActivePort");
        if (!Files.exists(portFile)) {
            return null;
        }
        try {
            return Files.readString(portFile).trim();
        } catch (IOException ignored) {
            return null;
        }
    }

    public static int findFreePort() throws IOException {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    public static String resolveChromeExecutable() {
        List<String> candidates = List.of(
                "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
                "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
                "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
                "google-chrome",
                "chromium",
                "chrome",
                "msedge"
        );
        for (String candidate : candidates) {
            if (candidate.contains("\\") || candidate.contains("/")) {
                var path = Path.of(candidate);
                if (Files.exists(path)) {
                    return candidate;
                }
            } else {
                String path = System.getenv("PATH");
                if (path != null && path.contains(candidate)) {
                    return candidate;
                }
            }
        }
        return "chrome";
    }
}






































































