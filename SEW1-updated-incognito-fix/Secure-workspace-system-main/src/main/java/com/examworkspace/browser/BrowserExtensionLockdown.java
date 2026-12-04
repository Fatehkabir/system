package com.examworkspace.browser;

import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exam-time extension lockdown for the student machine, written while the student
 * is inside a room and removed when the student leaves (and on JVM shutdown).
 *
 * <p><b>The hole this closes.</b> The managed exam browser
 * ({@link ManagedChromeLauncher#openSecureExamUrl(String)}) opens teacher-allowed
 * websites in an Incognito/InPrivate window to keep the student's extensions away
 * from the exam. But Chromium's incognito only disables extensions <i>by default</i>:
 * any extension the student explicitly switched to "Allow in incognito"
 * (chrome://extensions &rarr; Details &rarr; Allow in Incognito) keeps running inside
 * the managed window. That is exactly how an AI sidebar (ChatGPT, Sider, Monica,
 * Merlin, Copilot ...) rides along on an allowed exam page.</p>
 *
 * <p><b>The fix.</b> While the exam is running, this class writes the Chromium
 * enterprise policy {@code ExtensionInstallBlocklist} with the single entry {@code "*"}
 * under {@code HKCU\Software\Policies\...} for every Chromium-family browser. This is
 * the documented, supported way to switch extensions off completely:</p>
 * <ul>
 *   <li>every already-installed extension becomes <b>disabled</b> -- normal windows
 *       and incognito windows alike, regardless of its "Allow in incognito" toggle;</li>
 *   <li>installing new extensions during the exam is <b>blocked</b>;</li>
 *   <li>the browser itself still works, so the URL allowlist, the managed
 *       incognito windows and every other feature are unaffected.</li>
 * </ul>
 *
 * <p>{@code HKCU} needs no administrator rights (the same registry approach the
 * precision-touchpad fix in {@code ui.SystemInputGuard} uses), applies to the current
 * Windows user only, and is visible in chrome://policy as a normal enterprise policy.</p>
 *
 * <p><b>Repair safety.</b> The blocklist entry is written under the fixed value name
 * {@link #MARKER_VALUE} so a school IT-managed blocklist (which uses 1, 2, 3, ...) is
 * never touched: only our own value is ever deleted again. If we created the
 * {@code ExtensionInstallBlocklist} key ourselves, it is deleted too (only when it
 * ended up empty). Removal happens when the student leaves the room, and again from
 * a JVM shutdown hook, so normal exits always clean up. A leftover marker from a
 * force-killed process is re-removed at the next apply/remove call, so a student
 * machine heals itself the next time the app runs.</p>
 *
 * <p><b>Known limits (honest ones).</b> A Chromium browser that is <i>already</i>
 * running when the policy appears re-reads policies at its next launch or its
 * periodic policy refresh; every browser started after the lockdown is covered
 * instantly. Firefox is not Chromium and ignores these policies (it is not covered
 * by the managed launcher either). As a second net,
 * {@link IncognitoExtensionScanner} detects incognito-enabled extensions on disk and
 * reports them through the violation pipeline.</p>
 *
 * <p>On non-Windows systems every method is a silent no-op, so the code is safe to
 * call from shared paths and unit tests.</p>
 */
public final class BrowserExtensionLockdown {

    private static final String LOG_PREFIX = "[ExtensionLockdown] ";

    /**
     * The registry value name we use for the {@code "*"} entry inside
     * {@code ExtensionInstallBlocklist}. A deliberately distinctive number far above
     * the handful of values an IT administrator would ever use (they fill 1, 2, 3, ...),
     * so apply/remove can always recognise its own entry.
     */
    static final String MARKER_VALUE = "9100";

    /** The policy entry that blocks every extension, documented by Chromium. */
    static final String BLOCK_ALL = "*";

    /** The policy sub-key under each browser root that holds the block list. */
    static final String BLOCKLIST_SUBKEY = "ExtensionInstallBlocklist";

    /**
     * Chromium-family policy roots under {@code HKCU\Software\Policies}, in stable
     * order. Key = registry path of the browser's policy key, value = display name.
     */
    static final Map<String, String> BROWSER_POLICY_ROOTS = new LinkedHashMap<>();

    static {
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\Google\\Chrome", "Google Chrome");
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\Chromium", "Chromium");
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\Microsoft\\Edge", "Microsoft Edge");
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\BraveSoftware\\Brave", "Brave");
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\Vivaldi", "Vivaldi");
        BROWSER_POLICY_ROOTS.put("Software\\Policies\\Opera Software\\Opera", "Opera");
    }

    private static final Object LIFECYCLE_LOCK = new Object();
    private static volatile boolean engaged;
    private static Thread shutdownHook;

    /** Keys this process created itself (safe to delete whole on removal). */
    private static final Map<String, Boolean> createdBlocklistKeys = new LinkedHashMap<>();

    private BrowserExtensionLockdown() {
    }

    /**
     * Applies the extension lockdown for the running exam. Idempotent: a second
     * call while already engaged does nothing. Never throws.
     */
    public static void engage() {
        synchronized (LIFECYCLE_LOCK) {
            if (engaged) {
                return;
            }
            engaged = true;
            if (!Platform.isWindows()) {
                log("non-Windows system - lockdown not applicable");
                return;
            }
            removeStaleMarkers();  // heal a marker left by a force-killed previous run
            for (Map.Entry<String, String> browser : BROWSER_POLICY_ROOTS.entrySet()) {
                String blocklistPath = browser.getKey() + "\\" + BLOCKLIST_SUBKEY;
                applyBlocklist(browser.getKey(), blocklistPath, browser.getValue());
            }
            installShutdownHook();
            log("extension lockdown ENGAGED (ExtensionInstallBlocklist=*) - all extensions "
                    + "disabled in every Chromium browser, incognito included");
        }
    }

    /**
     * Removes the extension lockdown. Idempotent, never throws, and safe to call
     * even when the lockdown was never engaged (it only ever deletes our own
     * {@link #MARKER_VALUE} entries).
     */
    public static void release() {
        synchronized (LIFECYCLE_LOCK) {
            uninstallShutdownHook();
            engaged = false;
            if (!Platform.isWindows()) {
                return;
            }
            removeStaleMarkers();
            log("extension lockdown RELEASED - browsers are back to normal");
        }
    }

    // ── registry plumbing ────────────────────────────────────────────────────

    private static void applyBlocklist(String browserRoot, String blocklistPath, String browserName) {
        try {
            boolean created = ensureKeyPath(WinReg.HKEY_CURRENT_USER, blocklistPath);
            Map<String, Object> existing = readValues(blocklistPath);

            // If any existing entry already blocks everything, our marker adds nothing.
            for (Object value : existing.values()) {
                if (BLOCK_ALL.equals(value)) {
                    createdBlocklistKeys.put(blocklistPath, false);
                    log(browserName + ": an ExtensionInstallBlocklist '*' entry already exists - nothing to add");
                    return;
                }
            }

            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, blocklistPath, MARKER_VALUE, BLOCK_ALL);
            createdBlocklistKeys.put(blocklistPath, created);
            log(browserName + ": ExtensionInstallBlocklist['" + MARKER_VALUE + "'] = '*' written"
                    + (created ? " (key created by us)" : " (existing key, our value added)"));
        } catch (Throwable t) {
            createdBlocklistKeys.put(blocklistPath, false);
            log(browserName + ": could not apply extension lockdown: " + t.getMessage());
        }
    }

    /** Deletes only the values/keys this class wrote (stale markers included). */
    private static void removeStaleMarkers() {
        for (Map.Entry<String, String> browser : BROWSER_POLICY_ROOTS.entrySet()) {
            String blocklistPath = browser.getKey() + "\\" + BLOCKLIST_SUBKEY;
            try {
                Map<String, Object> values = readValues(blocklistPath);
                if (values.isEmpty() || !values.containsKey(MARKER_VALUE)) {
                    continue;
                }
                Object data = values.get(MARKER_VALUE);
                if (!BLOCK_ALL.equals(data)) {
                    continue;  // somebody else's value under our name - leave it alone
                }
                Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, blocklistPath, MARKER_VALUE);
                boolean createdByUs = Boolean.TRUE.equals(createdBlocklistKeys.get(blocklistPath));
                if (createdByUs && readValues(blocklistPath).isEmpty()) {
                    try {
                        Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, blocklistPath);
                        log(browser.getValue() + ": empty blocklist key we created was removed");
                    } catch (Throwable ignored) {
                        // key gained values meanwhile - keep it, it is harmless when empty
                    }
                }
                log(browser.getValue() + ": ExtensionInstallBlocklist marker removed");
            } catch (Throwable t) {
                log(browser.getValue() + ": could not remove blocklist marker: " + t.getMessage());
            }
        }
        createdBlocklistKeys.clear();
    }

    /**
     * Opens-or-creates every segment of a registry path under {@code HKCU}
     * ({@code RegCreateKeyEx} only creates the final key, so the parents are
     * walked explicitly).
     *
     * @return true when the FINAL key did not exist before and was created now
     */
    private static boolean ensureKeyPath(WinReg.HKEY root, String path) {
        String[] segments = path.split("\\\\");
        StringBuilder walked = new StringBuilder();
        boolean createdFinal = false;
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                walked.append('\\');
            }
            walked.append(segments[i]);
            String current = walked.toString();
            if (!Advapi32Util.registryKeyExists(root, current)) {
                Advapi32Util.registryCreateKey(root, current);
                createdFinal = i == segments.length - 1;
            }
        }
        return createdFinal;
    }

    /** All values of a key, or an empty map when the key is missing or unreadable. */
    private static Map<String, Object> readValues(String path) {
        try {
            if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path)) {
                return Map.of();
            }
            Map<String, Object> values = Advapi32Util.registryGetValues(WinReg.HKEY_CURRENT_USER, path);
            return values == null ? Map.of() : values;
        } catch (Throwable t) {
            return Map.of();
        }
    }

    private static void installShutdownHook() {
        if (shutdownHook != null) {
            return;
        }
        shutdownHook = new Thread(() -> {
            try {
                release();
            } catch (Throwable ignored) {
            }
        }, "extension-lockdown-cleanup");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    private static void uninstallShutdownHook() {
        Thread hook = shutdownHook;
        shutdownHook = null;
        if (hook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (Throwable ignored) {
                // JVM already shutting down - the hook itself will do the cleanup
            }
        }
    }

    private static void log(String message) {
        System.err.println(LOG_PREFIX + message);
    }
}
