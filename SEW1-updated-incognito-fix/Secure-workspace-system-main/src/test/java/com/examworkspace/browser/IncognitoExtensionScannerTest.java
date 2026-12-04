package com.examworkspace.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the "Allow in Incognito" bypass detector: the tiny JSON walker that
 * reads Chromium's Secure Preferences / Preferences files must find every enabled
 * extension the student granted incognito access, ignore disabled and
 * non-incognito ones, and read the manifest name -- on synthetic profile trees,
 * so this runs on any OS.
 */
class IncognitoExtensionScannerTest {

    /** Mimics a real Chrome Secure Preferences: protection.macs BEFORE settings, nested objects, escaped names. */
    private static final String REALISTIC_SECURE_PREFS = "{"
            + "\"profile\":{\"name\":\"Person 1\",\"icon\":\"chrome\"},"
            + "\"extensions\":{"
            + "\"protection\":{"
            +   "\"macs\":{\"settings\":{"
            +       "\"aabbccddeeffgghhiijjkkllmmnnoo01\":{\"mac\":\"ABCDEF0123456789\",\"super_mac\":\"FEDCBA9876543210\"},"
            +       "\"aabbccddeeffgghhiijjkkllmmnnoo02\":{\"mac\":\"1122334455667788\"}"
            +   "}}"
            + "},"
            + "\"settings\":{"
            +   "\"aabbccddeeffgghhiijjkkllmmnnoo01\":{"
            +     "\"active_permissions\":{\"api\":[\"storage\",\"tabs\"],\"explicit_host\":[\"https://*/*\"],"
            +       "\"manifest_permissions\":[],\"scriptable_host\":[]},"
            +     "\"creation_flags\":38,"
            +     "\"events\":[],"
            +     "\"from_webstore\":true,"
            +     "\"incognito\":true,"
            +     "\"location\":1,"
            +     "\"manifest\":{"
            +       "\"description\":\"ChatGPT sidebar with \\\"sticky\\\" notes and \\\\ paths\","
            +       "\"name\":\"Sider: ChatGPT Sidebar\","
            +       "\"version\":\"9.9.9\""
            +     "},"
            +     "\"path\":\"C:\\\\Users\\\\student\\\\AppData\\\\Local\\\\Temp\\\\unpacked\","
            +     "\"state\":1"
            +   "},"
            +   "\"aabbccddeeffgghhiijjkkllmmnnoo02\":{"
            +     "\"incognito\":true,"
            +     "\"state\":0,"
            +     "\"manifest\":{\"name\":\"Disabled One\"}"
            +   "},"
            +   "\"aabbccddeeffgghhiijjkkllmmnnoo03\":{"
            +     "\"state\":1,"
            +     "\"manifest\":{\"name\":\"uBlock Origin\"}"
            +   "},"
            +   "\"aabbccddeeffgghhiijjkkllmmnnoo04\":{"
            +     "\"incognito\":true,"
            +     "\"disable_reasons\":[1,4],"
            +     "\"manifest\":{\"name\":\"Monica - ChatGPT AI Assistant\"}"
            +   "},"
            +   "\"aabbccddeeffgghhiijjkkllmmnnoo05\":{"
            +     "\"incognito\":true,"
            +     "\"disable_reasons\":[],"
            +     "\"manifest\":{\"name\":\"Merlin AI Assistant\"}"
            +   "}"
            + "}"
            + "},"
            + "\"browser\":{\"show_home_button\":true}"
            + "}";

    @TempDir
    Path tempDir;

    private Path writeProfile(String profileName, String fileName, String content) throws IOException {
        Path profile = tempDir.resolve("User Data").resolve(profileName);
        Files.createDirectories(profile);
        Files.writeString(profile.resolve(fileName), content);
        return profile;
    }

    @Test
    void realisticFileFindsOnlyEnabledIncognitoExtensions() {
        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.parseProfilePreferences(REALISTIC_SECURE_PREFS, "Google Chrome");

        assertEquals(2, found.size(), "enabled + incognito only: Sider and Merlin");
        assertTrue(found.stream().anyMatch(e -> e.name().equals("Sider: ChatGPT Sidebar")));
        assertTrue(found.stream().anyMatch(e -> e.name().equals("Merlin AI Assistant")));

        IncognitoExtensionScanner.IncognitoExtension sider = found.stream()
                .filter(e -> e.name().equals("Sider: ChatGPT Sidebar")).findFirst().orElseThrow();
        assertEquals("aabbccddeeffgghhiijjkkllmmnnoo01", sider.id());
        assertEquals("Google Chrome", sider.browser());
        assertTrue(sider.aiCapable(), "Sider: ChatGPT Sidebar must classify as AI");
    }

    @Test
    void escapedManifestNameIsUnescaped() {
        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.parseProfilePreferences(REALISTIC_SECURE_PREFS, "Google Chrome");
        IncognitoExtensionScanner.IncognitoExtension sider = found.stream()
                .filter(e -> e.id().endsWith("01")).findFirst().orElseThrow();
        assertEquals("Sider: ChatGPT Sidebar", sider.name());
    }

    @Test
    void jsonWithoutExtensionsStoreIsNotAWalkableMap() {
        String profile = "{\"profile\":{\"name\":\"x\"},\"browser\":{\"window\":1}}";
        assertTrue(IncognitoExtensionScanner.parseProfilePreferences(profile, "Edge").isEmpty());
        assertTrue(IncognitoExtensionScanner.parseProfilePreferences("{\"foo\":", "Edge").isEmpty());
        assertTrue(IncognitoExtensionScanner.parseProfilePreferences("", "Edge").isEmpty());
    }

    @Test
    void scanUserDataRootReadsProfilesAndSkipsSystemGuestOnes() throws IOException {
        writeProfile("Default", "Secure Preferences", REALISTIC_SECURE_PREFS);
        writeProfile("System Profile", "Secure Preferences", REALISTIC_SECURE_PREFS);
        writeProfile("Guest Profile", "Secure Preferences", REALISTIC_SECURE_PREFS);

        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.scanUserDataRoot(tempDir.resolve("User Data"), "Google Chrome");

        assertEquals(2, found.size(), "System/Guest profiles are skipped, so exactly Default's 2 hits remain");
    }

    @Test
    void preferencesFileIsUsedWhenSecurePreferencesMissing() throws IOException {
        writeProfile("Default", "Preferences", REALISTIC_SECURE_PREFS);

        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.scanUserDataRoot(tempDir.resolve("User Data"), "Google Chrome");

        assertEquals(2, found.size());
    }

    @Test
    void securePreferencesWinWhenBothFilesExist() throws IOException {
        writeProfile("Default", "Secure Preferences", REALISTIC_SECURE_PREFS);
        // a decoy in Preferences with a DIFFERENT extra extension must NOT double-count
        writeProfile("Default", "Preferences", "{\"extensions\":{\"settings\":{"
                + "\"aabbccddeeffgghhiijjkkllmmnnoo01\":{\"incognito\":true,\"state\":1,"
                + "\"manifest\":{\"name\":\"Sider: ChatGPT Sidebar\"}}}}}");

        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.scanUserDataRoot(tempDir.resolve("User Data"), "Google Chrome");

        assertEquals(2, found.size(), "profile parse stops at the first file that holds a settings store");
    }

    @Test
    void emptyProfileTreeYieldsNothing() throws IOException {
        Files.createDirectories(tempDir.resolve("User Data").resolve("Default"));
        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.scanUserDataRoot(tempDir.resolve("User Data"), "Google Chrome");
        assertTrue(found.isEmpty());
    }

    @Test
    void nonAiExtensionsAreFlaggedButNotAiCapable() {
        String json = "{\"extensions\":{\"settings\":{"
                + "\"cccccccccccccccccccccccccccccccc\":{"
                +   "\"incognito\":true,\"state\":1,"
                +   "\"manifest\":{\"name\":\"uBlock Origin Lite\"}"
                + "}}}}";
        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.parseProfilePreferences(json, "Brave");
        assertEquals(1, found.size());
        assertFalse(found.get(0).aiCapable(), "an ad blocker is not an AI tool");
        assertEquals("Brave", found.get(0).browser());
    }

    @Test
    void aiClassification() {
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Sider: ChatGPT Sidebar"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Monica - ChatGPT AI Assistant"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Microsoft Copilot"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Google Gemini"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Perplexity - AI search"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("Merlin AI Assistant"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("DeepSeek Chat"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("harpa ai"));
        assertTrue(IncognitoExtensionScanner.looksLikeAiExtension("OpenAI GPT-4 Helper"));

        assertFalse(IncognitoExtensionScanner.looksLikeAiExtension("uBlock Origin"));
        assertFalse(IncognitoExtensionScanner.looksLikeAiExtension("Grammarly"));   // borderline, non-AI keyword
        assertFalse(IncognitoExtensionScanner.looksLikeAiExtension("Momentum"));
        assertFalse(IncognitoExtensionScanner.looksLikeAiExtension(""));
        assertFalse(IncognitoExtensionScanner.looksLikeAiExtension(null));
    }

    @Test
    void extensionWithoutNameFallsBackToId() {
        String json = "{\"extensions\":{\"settings\":{"
                + "\"dddddddddddddddddddddddddddddddd\":{"
                +   "\"incognito\":true,\"state\":1"
                + "}}}}";
        List<IncognitoExtensionScanner.IncognitoExtension> found =
                IncognitoExtensionScanner.parseProfilePreferences(json, "Edge");
        assertEquals(1, found.size());
        assertEquals("dddddddddddddddddddddddddddddddd", found.get(0).name());
    }
}
