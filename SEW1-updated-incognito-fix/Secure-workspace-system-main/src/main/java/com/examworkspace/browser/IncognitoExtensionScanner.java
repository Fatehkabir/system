package com.examworkspace.browser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects browser extensions the student has explicitly allowed to run in
 * Incognito / InPrivate windows -- the exact bypass that defeats the managed
 * exam browser: the student opens chrome://extensions once, flips
 * "Allow in Incognito" for an AI sidebar, and from then on the assistant rides
 * along inside every incognito window the app launches.
 *
 * <p>The "Allow in Incognito" choice is persisted by Chromium inside the profile's
 * {@code Secure Preferences} file (older builds: {@code Preferences}) as an
 * {@code "incognito": true} flag inside {@code extensions.settings.<extension-id>}.
 * This class reads those files (read-only, no admin rights needed) for the default
 * locations of Google Chrome, Chrome Canary, Microsoft Edge, Brave and Vivaldi, and
 * returns every <i>enabled</i> extension with incognito access together with its
 * manifest name.</p>
 *
 * <p>The parser is a small balanced-brace JSON walker with no external dependency
 * (the project does not ship a JSON library). It only needs to be tolerant, not
 * complete: anything it cannot understand is skipped, and a failed scan never
 * throws -- it simply reports nothing. Runtime enforcement is the job of
 * {@link BrowserExtensionLockdown}; this scanner is the detection net that fires
 * when the policy layer could not be applied or was tampered with.</p>
 *
 * <p>{@link #looksLikeAiExtension(String)} classifies an extension name/id as an
 * AI assistant/cheating tool, so {@code monitor.StudentRoomMonitor} can escalate
 * AI tools to a full violation (screenshot + lock + teacher alert) while a
 * harmless incognito-enabled add-on (an ad blocker) only produces a local
 * warning.</p>
 */
public final class IncognitoExtensionScanner {

    /** One extension that would run inside the managed incognito browser session. */
    public record IncognitoExtension(String id, String name, String browser, boolean aiCapable) {

        @Override
        public String toString() {
            return "\"" + name + "\" [" + browser + ", " + id + "]";
        }
    }

    private static final String LOG_PREFIX = "[IncognitoExtensionScanner] ";

    /** Chrome/Edge pseudo-profiles that hold no user extensions. */
    private static final Set<String> SKIPPED_PROFILE_DIRS = Set.of(
            "system profile", "guest profile", "crashes", "component_crx_cache",
            "extensions_crx_cache", "optimization_guide_model_store", "shader_cache",
            "grpc_cache", "graphitedawn", "safemonitoring"
    );

    /** Largest preferences file we are willing to parse (they are normally &lt; 5 MB). */
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;

    /**
     * Chromium browser user-data roots, relative to {@code %LOCALAPPDATA%}.
     * Element layout: {relative path to "User Data" parent, display name}.
     */
    static final List<String[]> BROWSER_USER_DATA_ROOTS = List.of(
            new String[]{"Google\\Chrome", "Google Chrome"},
            new String[]{"Google\\Chrome SxS", "Google Chrome Canary"},
            new String[]{"Microsoft\\Edge", "Microsoft Edge"},
            new String[]{"BraveSoftware\\Brave-Browser", "Brave"},
            new String[]{"Vivaldi", "Vivaldi"}
    );

    /** Keywords that mark an extension as an AI assistant / chat / cheating tool. */
    private static final String[] AI_KEYWORDS = {
            "chatgpt", "gpt-4", "gpt-5", "gpt4", "gpt5", "openai", "copilot", "gemini",
            "bard", "claude", "anthropic", "perplexity", "deepseek", "poe - fast",
            "sider", "monica", "merlin", "maxai", "harpa", "quillbot", "jasper",
            "chatsonic", "writesonic", "rytr", "sudowrite", "you.com", "poe.com",
            "character.ai", "janitor.ai", "spicychat", "chatbot", "ai chat",
            "ai assistant", "ai sidebar", "ai writer", "ai helper", "ai search",
            "ai summary", "ask ai", "chat ai", "ai tool", "studyai", "examai"
    };

    private static final Pattern INCOGNITO_TRUE = Pattern.compile("\"incognito\"\\s*:\\s*true");
    private static final Pattern STATE_DISABLED = Pattern.compile("\"state\"\\s*:\\s*([0-9]+)");
    private static final Pattern DISABLE_REASONS = Pattern.compile("\"disable_reasons\"\\s*:\\s*\\[([^\\]]*)\\]");

    private IncognitoExtensionScanner() {
    }

    // ── entry points ─────────────────────────────────────────────────────────

    /**
     * Scans the default install locations of all known Chromium browsers for
     * incognito-enabled extensions. Never throws; on non-Windows machines with no
     * browser profiles it simply returns an empty list.
     */
    public static List<IncognitoExtension> scan() {
        List<IncognitoExtension> found = new ArrayList<>();
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null || localAppData.isBlank()) {
            return found;
        }
        Path base = Path.of(localAppData);
        for (String[] root : BROWSER_USER_DATA_ROOTS) {
            Path userData = base.resolve(root[0]).resolve("User Data");
            if (Files.isDirectory(userData)) {
                found.addAll(scanUserDataRoot(userData, root[1]));
            }
        }
        return found;
    }

    /**
     * Scans one browser "User Data" directory (the folder that contains profile
     * folders such as {@code Default}, {@code Profile 1}, ...). Used by {@link #scan()}
     * and directly by unit tests with synthetic profile trees.
     */
    public static List<IncognitoExtension> scanUserDataRoot(Path userDataRoot, String browserName) {
        List<IncognitoExtension> found = new ArrayList<>();
        if (userDataRoot == null || !Files.isDirectory(userDataRoot)) {
            return found;
        }
        List<Path> profileDirs;
        try (var stream = Files.list(userDataRoot)) {
            profileDirs = stream.filter(Files::isDirectory).toList();
        } catch (IOException | SecurityException e) {
            log("cannot list " + userDataRoot + ": " + e.getMessage());
            return found;
        }
        for (Path profileDir : profileDirs) {
            String dirName = profileDir.getFileName().toString().toLowerCase(Locale.ROOT);
            if (SKIPPED_PROFILE_DIRS.contains(dirName)) {
                continue;
            }
            scanProfile(profileDir, browserName, found);
        }
        return found;
    }

    /** Secure Preferences first (where the incognito flag lives in modern Chromium), then Preferences. */
    private static void scanProfile(Path profileDir, String browserName, List<IncognitoExtension> found) {
        for (String fileName : new String[]{"Secure Preferences", "Preferences"}) {
            Path prefs = profileDir.resolve(fileName);
            if (!Files.isRegularFile(prefs)) {
                continue;
            }
            String json;
            try {
                if (Files.size(prefs) > MAX_FILE_BYTES) {
                    log("skipping oversized " + prefs);
                    continue;
                }
                json = Files.readString(prefs, StandardCharsets.UTF_8);
            } catch (IOException | SecurityException e) {
                // profile in use by a running browser or unreadable - skip quietly
                continue;
            }
            if (parseInto(json, browserName, found)) {
                return;  // the authoritative extension store of this profile was parsed
            }
            // structure not present in this file - fall through to the next candidate
        }
    }

    // ── parsing ──────────────────────────────────────────────────────────────

    /**
     * Extracts every enabled extension with {@code "incognito": true} from the
     * {@code extensions.settings} map of a Chromium preferences JSON. Returns an
     * empty list when the structure is present but nothing qualifies.
     */
    public static List<IncognitoExtension> parseProfilePreferences(String json, String browserName) {
        List<IncognitoExtension> found = new ArrayList<>();
        parseInto(json, browserName, found);
        return found;
    }

    /**
     * Same as {@link #parseProfilePreferences(String, String)} but appends into an
     * existing list.
     *
     * @return true when at least one {@code extensions.settings} map was found and
     *         walked (even if nothing qualified), false when this file does not
     *         hold an extension store at all
     */
    private static boolean parseInto(String json, String browserName, List<IncognitoExtension> out) {
        if (json == null || json.isEmpty()) {
            return false;
        }
        int extensionsAt = indexOfJsonKey(json, "\"extensions\"", 0);
        if (extensionsAt < 0) {
            return false;
        }
        // Real Secure Preferences files can contain several "settings" maps
        // (protection.macs comes before extensions.settings), so every candidate
        // map is walked and the results merged. The macs maps hold no incognito
        // flags, so this can never create false positives.
        boolean walkedAnyMap = false;
        // ids already REPORTED as hits (not merely seen in other maps -- the
        // protection.macs map reuses the same extension ids and must not
        // swallow the real settings entries)
        java.util.Set<String> reportedIds = new java.util.HashSet<>();
        int searchFrom = extensionsAt;
        int quotedKeyLen = "\"settings\"".length();
        while (searchFrom >= 0) {
            int settingsAt = indexOfJsonKey(json, "\"settings\"", searchFrom);
            if (settingsAt < 0) {
                break;
            }
            searchFrom = settingsAt + quotedKeyLen;
            int mapStart = json.indexOf('{', settingsAt + quotedKeyLen);
            if (mapStart < 0) {
                break;
            }
            int mapEnd = matchingBrace(json, mapStart);
            if (mapEnd < 0) {
                break;                       // truncated file - stop
            }
            walkExtensionMap(json, mapStart, mapEnd, browserName, reportedIds, out);
            walkedAnyMap = true;
        }
        return walkedAnyMap;
    }

    /** Walks one {@code settings} map: { "<ext-id>": { ... }, "<ext-id>": { ... } ... }. */
    private static void walkExtensionMap(String json, int mapStart, int mapEnd, String browserName,
                                         java.util.Set<String> reportedIds, List<IncognitoExtension> out) {
        int cursor = mapStart + 1;
        while (cursor < mapEnd) {
            int keyOpen = json.indexOf('"', cursor);
            if (keyOpen < 0 || keyOpen >= mapEnd) {
                break;
            }
            int keyClose = json.indexOf('"', keyOpen + 1);
            if (keyClose < 0 || keyClose >= mapEnd) {
                break;
            }
            String id = json.substring(keyOpen + 1, keyClose);
            int colon = json.indexOf(':', keyClose);
            int brace = json.indexOf('{', keyClose);
            if (colon < 0 || brace < 0 || colon > brace) {
                cursor = keyClose + 1;      // value is not an object - move on
                continue;
            }
            int entryEnd = matchingBrace(json, brace);
            if (entryEnd < 0 || entryEnd > mapEnd) {
                break;                       // truncated file - stop
            }
            String entry = json.substring(brace, entryEnd + 1);
            addIfEnabledIncognito(out, id, entry, browserName, reportedIds);
            cursor = entryEnd + 1;
        }
    }

    private static void addIfEnabledIncognito(List<IncognitoExtension> found, String id, String entry,
                                              String browserName, java.util.Set<String> reportedIds) {
        if (!INCOGNITO_TRUE.matcher(entry).find()) {
            return;  // never granted incognito access
        }
        if (isDisabled(entry)) {
            return;
        }
        if (!reportedIds.add(id)) {
            return;  // same id already reported from an earlier candidate map
        }
        String name = extractManifestName(entry);
        if (name == null || name.isBlank()) {
            name = id;
        }
        boolean ai = looksLikeAiExtension(name) || looksLikeAiExtension(id);
        found.add(new IncognitoExtension(id, name, browserName, ai));
    }

    /** Chromium marks extensions disabled either by state != 1 or a non-empty disable_reasons. */
    static boolean isDisabled(String entry) {
        Matcher state = STATE_DISABLED.matcher(entry);
        if (state.find()) {
            try {
                if (Integer.parseInt(state.group(1)) != 1) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                return true;
            }
        }
        Matcher reasons = DISABLE_REASONS.matcher(entry);
        if (reasons.find()) {
            String inner = reasons.group(1);
            if (!inner.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** The {@code manifest.name} string inside one extension entry (JSON-unescaped). */
    static String extractManifestName(String entry) {
        int manifestAt = indexOfJsonKey(entry, "\"manifest\"", 0);
        if (manifestAt < 0) {
            return null;
        }
        int nameAt = indexOfJsonKey(entry, "\"name\"", manifestAt);
        if (nameAt < 0) {
            return null;
        }
        int colon = entry.indexOf(':', nameAt + "\"name\"".length());
        if (colon < 0) {
            return null;
        }
        int open = entry.indexOf('"', colon);
        if (open < 0) {
            return null;
        }
        StringBuilder name = new StringBuilder();
        for (int i = open + 1; i < entry.length(); i++) {
            char c = entry.charAt(i);
            if (c == '\\' && i + 1 < entry.length()) {
                char next = entry.charAt(++i);
                switch (next) {
                    case '"' -> name.append('"');
                    case '\\' -> name.append('\\');
                    case 'n' -> name.append(' ');
                    case 't' -> name.append(' ');
                    case 'u' -> {
                        try {
                            name.append((char) Integer.parseInt(entry.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (RuntimeException ignored) {
                        }
                    }
                    default -> name.append(next);
                }
                continue;
            }
            if (c == '"') {
                return name.toString();
            }
            name.append(c);
        }
        return name.isEmpty() ? null : name.toString();
    }

    /**
     * True when the given extension name or id looks like an AI assistant / chat
     * tool (the family students use to answer exam questions). Deliberately
     * keyword-based and generous: the lockdown layer blocks everything anyway,
     * this classification only decides lock-vs-warning for the detection net.
     */
    public static boolean looksLikeAiExtension(String nameOrId) {
        if (nameOrId == null) {
            return false;
        }
        String v = nameOrId.toLowerCase(Locale.ROOT);
        for (String keyword : AI_KEYWORDS) {
            if (v.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    // ── tiny JSON walking helpers ────────────────────────────────────────────

    /** Index of the next occurrence of a JSON object key like {@code "settings"} (with colon after it). */
    private static int indexOfJsonKey(String text, String quotedKey, int fromIndex) {
        int search = fromIndex;
        while (true) {
            int at = text.indexOf(quotedKey, search);
            if (at < 0) {
                return -1;
            }
            int colon = text.indexOf(':', at + quotedKey.length());
            if (colon >= 0 && isOnlyWhitespaceBetween(text, at + quotedKey.length(), colon)) {
                return at;
            }
            search = at + quotedKey.length();
        }
    }

    private static boolean isOnlyWhitespaceBetween(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Index of the {@code '}'} that closes the object opened at {@code openAt}, skipping strings. */
    private static int matchingBrace(String text, int openAt) {
        int depth = 0;
        boolean inString = false;
        for (int i = openAt; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;  // skip escaped character
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{' -> depth++;
                case '}' -> {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
                default -> { }
            }
        }
        return -1;
    }

    private static void log(String message) {
        System.err.println(LOG_PREFIX + message);
    }
}
