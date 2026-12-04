# Exam Workspace — Update Report (SEW1)

**Date:** 31 October 2026
**Scope:** browser URL enforcement, false-violation fixes, UI improvements, bugs found & repaired

---

## 1. What you asked for → what was done

| Your request | Status |
|---|---|
| "it does not properly works for specific browser url. make the feature happen." | ✅ **Implemented end-to-end.** The system now reads the REAL address-bar URL of the foreground browser and enforces the room's website allowlist against it. |
| "some usual windows pop up or notification count it as violation, fix this i dont want them as violation." | ✅ **Fixed.** Three new layers of whitelisting: processes, window classes, and titles. |
| "make the UI more beautiful and organized." | ✅ Live Monitor table redesigned, website-restrictions dialog rebuilt for teachers, new styles. |
| "check the system perfectly and find the problems ... tell me and fix those" | ✅ 6 additional problems found and fixed (section 4). |

---

## 2. The browser URL feature — how it works now

### Before
The "Website restrictions" dialog saved rules to the database, but **nothing ever read the browser's URL**. If Chrome was an allowed app, any website was fine; if it wasn't allowed, even the exam website was flagged. The feature existed only on paper.

### After
1. **New `BrowserUrlAgent`** starts one small hidden PowerShell helper (built into every Windows 10/11). Once per second it:
   - gets the foreground window and its process id,
   - if the process is a browser (Chrome, Edge, Brave, Opera, Vivaldi, Firefox, …), asks **UI Automation** for the URL-looking text field near the top of the window — the real address bar, not the window title,
   - prints `pid|process|url` back to the app.
   The Java side keeps the newest reading (fresh for 3 s) and restarts the helper if it ever dies.

2. **New `BrowserProcesses`** classifies browsers, browser-internal pages (`chrome://new-tab-page`, `about:blank`, `edge://newtab`, …) and scheme-less address-bar values.

3. **`StudentRoomMonitor` now decides per URL.** When the teacher's website allowlist is ON and the foreground app is a browser:
   - approved page → **ALLOWED** (logged as "page is on the teacher's website allowlist"),
   - another website → **violation after the 5 s grace**, flagged as `chrome.exe — youtube.com`, with screenshot, teacher alert and lock — same as apps,
   - new-tab / internal page → **IDLE** — never flagged (opening the browser is not a crime),
   - URL unreadable → **STRICT MODE (updated later today, see section 8):** the browser is still flagged after a 10 s grace if the address bar stays unreadable — a non-allowed browser whose page is unknown may be on any website.

4. **The teacher's editor was rebuilt** (RoomView → "Website restrictions") — **and rebuilt again the same day as a proper add/remove list editor, see section 7.** Bare domains admit the site **and its subdomains** (and `www.`); a `/path` admits only that section. An "allowlist on but empty" save asks for confirmation instead of silently blocking everything.

5. **The URL appears in the teacher's Live Monitor** (App/Website column) and in the saved violation record.

### Safety properties (all covered by automated tests)
- `evil-wikipedia.org`, `wikipedia.org.evil.com`, `wikipedia.org@evil.com` stay blocked.
- Query strings and trailing dots are normalized; case-insensitive.
- HTTPS toggle and "block internal pages" still work.

---

## 3. Windows pop-ups / notifications — three whitelist layers

### Process layer (`SYSTEM_SHELL_PROCESSES` — 20 additions)
`runtimebroker`, `backgroundtaskhost`, `msedgewebview2` (Widgets/Copilot/Phone Link/Teams toasts), `widgets`, `widgetboard`, `widgetservice`, `phoneexperiencehost`, `yourphone`, `gamebar*` (Xbox Game Bar overlay), `musnotification`, `musnotifyicon`, `usoclient`, `wuauclt`, `wuapihost` (Windows Update toasts), `onedrive`, `audiodg`, `aggregatorhost`, `wmiprvse`, `dllhost`, `conhost`, `msmpeng`, `nissrv`, `securityhealthservice`, `nvcontainer` (NVIDIA overlay).

### Window-class layer (new)
`ForegroundMonitor` now also reports the Win32 window class. Class-based neutralization for:
`Shell_TrayWnd` (taskbar), `Shell_SecondaryTrayWnd`, `Progman` / `WorkerW` (desktop), `NotifyIconOverflowWindow`, Win11 tray-overflow islands, and `Windows.UI.Core.CoreWindow` **when the title is blank or a system alert** (so a real UWP app is still checked — see tests).

### Title layer (13 additions)
"New notification", "Notification center", "Date and time", "Battery saver", "Low battery", "Charging", "Windows Update", "Restart required", "Microsoft Defender", "Safely remove", plus the existing battery/network/volume patterns.

Real apps (Steam, VLC, a browser tab titled "New Tab", …) are **still flagged** — the tests prove both directions.

---

## 4. Other problems found & fixed

1. **`DashboardView` had a broken duplicate constructor** (`DashboardView(…, Teacher, RoomService, …, Teacher, RoomService)`): it assigned fields but **never built the sidebar or main content** — an empty screen if ever called. Removed (the real 3-arg constructor remains). Also removed the unused `masked()` helper.

2. **Pre-existing failing test in your project:** `UrlAllowlistPolicyTest.testCaseNormalizationTrailingDotAndDotSegments` expected `www.wikipedia.org` to be allowed by a `wikipedia.org` rule — but the matcher rejected every subdomain, so **this test was failing before this update**. Fixed in `hostMatch`: `www.` is now equivalent to the apex domain (look-alikes remain blocked). Test suite: **32/32 green.**

3. **`mvnw` wrapper was broken on Linux/macOS** — CRLF line endings made `./mvnw` fail with "cannot execute". Converted to LF (`mvnw.cmd` untouched). (If you run only on Windows this changes nothing for you — `mvnw.cmd` was always fine.)

4. **Two system tests depended on a physical display** and failed on any headless machine. They now use JUnit `Assumptions` to skip (they still run fully on your Windows PC).

5. **URL-policy loads are now failure-tolerant** — `RoomUrlPolicyService.loadPolicy(roomId)` never throws; if the DB hiccups, enforcement pauses and the app check keeps working.

6. **Live Monitor readability** — "Rule Breaker (Student)" column renamed to "Student"; student names bold, paths/times de-emphasized, URLs wrap in the App/Website column, softer row striping, header style for the dark theme.

---

## 5. Files changed / added

**Added**
- `src/test/java/com/examworkspace/WebsiteAllowlistTest.java` — 17 tests for all the new logic

**Modified (round 2 additions marked +)**
- `src/main/java/com/examworkspace/browser/BrowserUrlAgent.java` — UIA URL reader (embedded PowerShell helper) **+ process-name normalization (`chrome` ≡ `chrome.exe`), the enforcement blocker fix**
- `src/main/java/com/examworkspace/monitor/StudentRoomMonitor.java` — URL verdicts, 20 whitelist processes, window-class neutralization, 13 alert titles, URL-aware final pre-flag re-check **+ strict mode: unreadable URL flagged after 10 s grace; pre-flag re-check uses the real pid so an allowed page cancels the flag**
- `src/main/java/com/examworkspace/ui/RoomView.java` — website-restrictions dialog **+ rebuilt again as an add/remove list editor with kind chips, inline errors and a "browsers need not be allowed apps" hint**
- `src/main/java/com/examworkspace/ui/DashboardView.java` — removed broken duplicate constructor & dead code **+ room-password eye toggle now really toggles (masked ⇄ visible, icon & tooltip sync)**
- `src/main/java/com/examworkspace/ui/RoomDialogs.java` — **create-room / change-password dialogs use masked PasswordBox fields with reveal toggle (were plain text)**
- `src/main/java/com/examworkspace/monitor/ForegroundMonitor.java` — reports window class
- `src/main/java/com/examworkspace/browser/UrlAllowlistPolicy.java` — `parseFriendly()`, `describeRules()`, `www.` equivalence
- `src/main/java/com/examworkspace/room/RoomUrlPolicyService.java` — `loadPolicy(roomId)`, `isPolicyEnabled()`, never-throw reads
- `src/main/java/com/examworkspace/ui/RoomMonitorPanel.java` — Live Monitor polish, URL column wrapping
- `src/main/resources/com/examworkspace/app.css` — dialog & table styles
- `src/test/java/com/examworkspace/SecureWorkspaceSystemTest.java` — headless guards
- `mvnw` — CRLF → LF

---

## 6. Verified

- Full javac compile: **all 60 main sources + 3 test classes, 0 errors** (module-path compile against JavaFX & JNA, same as your `pom.xml` setup — your JDK 25 / JavaFX 26 build compiles the same sources unchanged).
- `UrlAllowlistPolicyTest` + `WebsiteAllowlistTest`: **26/26 green** — covers host/path matching, `www.` equivalence, look-alike rejection, internal pages, HTTPS toggle.
- `SecureWorkspaceSystemTest`: lock/unlock workflow, guest join/roster, heartbeat rejoin and the system-UI exemption all pass (2 screenshot tests auto-skip on a headless build machine; they run on Windows).
- New smoke checks: `chrome` ≡ `chrome.exe` ≡ full-path matching, agent line parsing, notification/toast neutrality.
- The PowerShell helper is Windows-10/11 stock (no installs, no admin rights); on other OSes the URL check silently degrades and **never** invents violations.

## 7. Same-day update round 2 — why the warning appeared but nothing happened

Testing with real Chrome exposed three more problems, all fixed in this build:

### 7.1 THE critical bug: `chrome` vs `chrome.exe`
`BrowserUrlAgent.currentUrl(pid, processName)` compared the process name from the
PowerShell helper (`chrome`) with the one from the foreground monitor (`chrome.exe`)
**as exact strings**. They never matched, so every URL lookup returned "unreadable",
and under the old never-punish-unreadable policy the monitor only warned and never
flagged or locked. **This is exactly the "message shows, after 5 seconds nothing
happens" behaviour you saw on every site.**
Fix: both names are now normalized (path, case and `.exe` suffix ignored) before
comparison, so `chrome` ≡ `chrome.exe` ≡ `C:\...\CHROME.EXE`.

### 7.2 Strict enforcement when the page address cannot be read
Previously an unreadable URL was *deliberately* never flagged. With Chrome not on the
allowed-apps list, a student could keep it that way and browse anywhere. Now:
- allowed URL (e.g. `socrative.com`) → fine, no warning at all;
- any other URL → warning at once, flag + lock after 5 s;
- address bar unreadable (helper still starting, browser refuses) → the browser is
  treated as a violation after a 10 s grace window (the extra 5 s is the fair chance
  for an allowed page to appear). The pre-flag re-check now passes the **real pid**,
  so if the teacher allowed the page a second ago, the flag is cancelled correctly.
- The student toast now says the truth: "…page address could not be read. Return to
  an allowed app within 10 seconds, or this will be reported."

### 7.3 Redesigned "Add website" UI (teacher side)
The raw one-per-line text area is gone. The Website restrictions dialog now has:
- a **Type a website → Add site** input (Enter works too; pasting several lines or
  `;`-separated entries adds them all);
- one **removable row per rule** with a kind chip (Whole site / Site section /
  Origin / Exact page), the address, and a plain-language description;
- inline errors ("Not a website: … — try something like socrative.com",
  "Already on the list: …");
- a hint that browsers do **not** need to be on the allowed-apps list — the site
  rules alone decide what students may open.

### 7.4 Room password visibility toggle now works (teacher side)
- The eye button on the room credentials card **actually toggles**: `••••••••` ↔ the
  password, with icon + tooltip switching (Show ⇄ Hide). It used to only flash a
  toast while the label showed the password in plain text all the time.
- **New room** and **Change password** dialogs now use masked password fields with
  the same reveal toggle (they were plain text fields before).

## 8. Notes

- The root file `query` (contains just `pgsql*`) looks like an accidental leftover — left untouched.
- Teacher workflow for the new feature: **Room → Website restrictions → toggle on → list sites (one per line) → Save.** Also add the browser (e.g. Chrome) as an allowed app only if you want it usable on non-website screens; with the allowlist on, the URL decides for browsers either way.

---

# Exam Workspace — Update Report (Lockdown Hardening)

**Date:** 3 December 2026
**Scope:** student lockdown input-hole fix — Windows key, Alt+Tab-family combos, and laptop touchpad swipe switching

---

## 9. The problem

The exam lockdown made the window fullscreen, always-on-top and hid the taskbar — but a student could still:

1. **Press the Windows key** to open the Start menu, or use Win+Tab / Win+D / Win+E / Win+arrow combinations to switch apps, show the desktop, or snap windows.
2. **Swipe on a laptop touchpad** — precision touchpads feed three- and four-finger swipes (Task View, app switcher, virtual-desktop switching) straight to the Windows shell, so they never pass through the keyboard queue at all.

Both paths also bypassed the violation monitor: switching to an empty virtual desktop changes no foreground process, so nothing was flagged, screenshotted or locked.

## 10. The fix — `ui.SystemInputGuard` (new class, 3 independent layers)

Wired into the existing lockdown lifecycle: `ExamWorkspaceApp.enterExamLockdown()` → `engage()`, `exitExamLockdown()` → `release()`. Every existing call site (scene attach/detach, teacher's exit-allowed toggle, minimize/fullscreen guards) is protected automatically. Teacher PCs never engage the guard; on non-Windows it is a silent no-op.

### Layer 1 — low-level keyboard hook (`WH_KEYBOARD_LL`, JNA)
Installed on a dedicated daemon thread with a Win32 message pump (a low-level hook is only serviced while its installing thread pumps messages). While the guard is engaged it swallows, before any application or the shell sees them:

| Blocked | Why |
|---|---|
| `VK_LWIN` / `VK_RWIN` (press **and** release) | Start menu + every Win+X combo (Win+Tab, Win+D, Win+E, Win+L, Win+arrow, ...) |
| Alt+Tab, Alt+Esc | app / window switching |
| Alt+F4, Alt+Space | closing or opening the window system menu of the fullscreen shell |
| Ctrl+Esc (incl. Ctrl+Shift+Esc) | Start menu and Task Manager |

Everything else passes untouched — typing in the secure answer sheet, Ctrl+C/V, arrows, F-keys (covered by unit tests). This layer also blocks the keystrokes that non-precision touchpad drivers (Synaptics/ELAN) synthesize for gestures, e.g. Ctrl+Win+Left/Right and Win+Tab. The callback catches every `Throwable`, returns in constant time, and forwards the original event pointer to the next hook (`CallNextHookEx`) so other software's hooks keep working.

### Layer 2 — foreground watchdog (every 500 ms)
When the foreground falls to a **Windows shell surface** — Start menu, Task View, search/toast hosts, the bare desktop (what a virtual-desktop switch leaves in front) — the exam window is re-asserted: re-topmost (`SetWindowPos`), then `SetForegroundWindow` with the standard ALT-tap trick, escalating to a minimize+restore focus steal after ~2 s if a surface refuses to let go. **It deliberately does nothing while a real application holds the foreground**, so the allowed-apps feature (Calculator, VS Code, ...) keeps working exactly as before, and disallowed apps remain the violation monitor's business. The watchdog also self-heals the keyboard hook if its thread ever dies.

### Layer 3 — precision-touchpad gesture suppression (best-effort, reversible)
While engaged, `ThreeFingerSlideEnabled` and `FourFingerSlideEnabled` under `HKCU\Software\Microsoft\Windows\CurrentVersion\PrecisionTouchPad` are set to `0` — exactly the values the Windows Settings app writes for the "Nothing" option — disabling the 3-finger app-switch/Task-View swipes and 4-finger virtual-desktop swipes at the source. Rules: values are only touched when they already exist (i.e. a precision touchpad is configured), the key is never created, originals are saved and restored on release **and** on JVM shutdown, and a restore failure never blocks the guard.

## 11. Files changed / added

**Added**
- `src/main/java/com/examworkspace/ui/SystemInputGuard.java` — the 3-layer guard (hook + watchdog + touchpad registry)
- `src/test/java/com/examworkspace/ui/SystemInputGuardTest.java` — 7 tests: full block/allow decision table (typing stays allowed, system combos blocked, Win keys blocked both ways), shell process/window-class classification, engage/release idempotency and leave-rejoin cycles

**Modified**
- `src/main/java/com/examworkspace/ExamWorkspaceApp.java` — `enterExamLockdown()` calls `SystemInputGuard.engage()`, `exitExamLockdown()` calls `SystemInputGuard.release()` (2 lines + comments; no other code touched)
- `target/classes` + `target/exam-workspace-0.1.0.jar` — refreshed with the updated classes (a full `mvnw package` on Windows rebuilds the same)

## 12. Verified

- Full compile with JDK 25: all 61 main sources, 0 errors.
- Test suite before the change: **44 tests, 42 passed, 2 auto-skipped (headless screenshot tests), 0 failed.**
- Test suite after the change: **51 tests, 49 passed, the same 2 skipped, 0 failed** — no previous feature regressed; the 7 new tests all pass.
- Known limitation (by design): if the app is killed non-gracefully mid-exam, the touchpad gestures stay "Nothing" until the next engage/release cycle or a Settings-app change; the keyboard hook dies automatically with the process (Windows removes hooks of dead processes).

---

# Exam Workspace — Update Report (Incognito AI-Extension Bypass Fix)

**Date:** 3 December 2026
**Scope:** closing the "Allow in Incognito" hole that let AI extensions run inside the managed exam browser, plus the silent `--disable-extensions` swallow when the student's own browser is already running

---

## 13. The problem

When the student opens a teacher-allowed website, `ManagedChromeLauncher.openSecureExamUrl()` launches it with `--incognito`/`--inprivate` + `--disable-extensions`. Two holes remained:

1. **"Allow in Incognito" (the reported hole).** Chromium incognito only disables extensions *by default*. Any extension the student explicitly flipped to **Allow in Incognito** (chrome://extensions → Details) keeps running inside the managed incognito window — so a pre-configured AI sidebar (ChatGPT, Sider, Monica, Merlin, Copilot, …) rides along on the allowed exam page. The window-title AI detector could not reliably see it, because side-panel extensions rarely change the window title of the page they sit on.
2. **The swallowed flags (found during analysis).** `--disable-extensions` and the AI `--disable-features` are *process-level* switches, but Chromium runs **one browser process per user-data-dir** and a second start only forwards its command line to the running instance. Because the launcher used the student's **default profile**, every click while the student's own Chrome/Edge was already open produced an incognito window in a process that **ignored all hardened flags**. The hardening worked only when the student's browser happened to be closed.

## 14. The fix — three independent layers

### Layer A — exam-time extension lockdown policy (`browser.BrowserExtensionLockdown`, new)
While the student is inside a room, the app writes the Chromium enterprise policy
`ExtensionInstallBlocklist = ["*"]` under `HKCU\Software\Policies\…` for Google Chrome,
Chromium, Microsoft Edge, Brave, Vivaldi and Opera. Documented Chromium behaviour:
every installed extension becomes **disabled — normal and incognito windows alike,
regardless of its "Allow in Incognito" toggle** — and new installs are blocked while
the exam runs. The browser itself is untouched, so the URL allowlist, managed windows
and every other feature keep working.

- `HKCU` needs **no administrator rights** (same registry idiom as the touchpad fix in `ui.SystemInputGuard`), and shows up in chrome://policy as a normal enterprise policy.
- **Repair safety:** the blocklist entry is written under the fixed value name `9100` — school IT-managed blocklists (values 1, 2, 3, …) are never touched; removal deletes only our value, and the key only if we created it and it is empty. Removal happens on room exit, again from a JVM shutdown hook, and stale markers from a force-killed process are healed at the next engage/release.
- Wired into the room lifecycle: `StudentRoomMonitor.start()` → `engage()`, `StudentRoomMonitor.stop()` → `release()`. Teacher PCs never engage it; non-Windows is a silent no-op.

### Layer B — dedicated exam browser profile (`browser.ManagedChromeLauncher`, upgraded)
`openSecureExamUrl()` now launches against a stable per-machine profile
`%LOCALAPPDATA%\ExamWorkspace\exam-browser-profile` (reused across clicks, so several
allowed URLs share one browser process instead of one process per click):

- the dedicated dir always belongs to a fresh process this app started → `--disable-extensions`, `--disable-component-extensions-with-background-pages` and the AI `--disable-features` are **actually in force** (hole 2 closed);
- the exam profile contains **zero extensions**, so there is nothing the student could switch to "Allow in Incognito" (hole 1 closed for the managed window);
- incognito/inprivate window flags unchanged; same method signature, so `StudentRoomView` and its Desktop/`start` fallback needed no change.

### Layer C — "Allow in Incognito" detection net (`browser.IncognitoExtensionScanner`, new)
Reads the Chromium profiles on disk (`Secure Preferences`, falling back to `Preferences`,
for Chrome / Chrome Canary / Edge / Brave / Vivaldi) and finds every **enabled** extension
with the `incognito: true` flag — the exact on-disk trace of the reported bypass.
`StudentRoomMonitor` scans roughly once a minute on its existing refresher thread:

- **AI/cheating-pattern extension** → full existing escalation path: screenshot → immediate lock → violation row for the Live Monitor (`ViolationStore.record`, offline queue when the DB is down) → lock mirrored in `LockStore`. The teacher sees `Microsoft Edge — AI extension "Sider: ChatGPT Sidebar" allowed in Incognito` exactly like any other violation.
- **Harmless extension** (e.g. an ad blocker) → one local warning toast, no lock, no violation row.
- Reported once per extension per session; a failed scan never throws and never invents violations.

### What did NOT change
URL allowlist matching, foreground monitoring, the 5 s/10 s grace windows, lock/unlock
codes, Live Monitor, screen share, submissions, `SystemInputGuard`, OAuth/auth — all
untouched. Layer C only *feeds into* the existing violation pipeline.

## 15. Files changed / added

**Added**
- `src/main/java/com/examworkspace/browser/BrowserExtensionLockdown.java` — HKCU `ExtensionInstallBlocklist = ["*"]` for the Chromium family, engage/release lifecycle, shutdown hook, stale-marker healing
- `src/main/java/com/examworkspace/browser/IncognitoExtensionScanner.java` — dependency-free balanced-brace JSON walker for `Secure Preferences`/`Preferences`, AI-keyword classification
- `src/test/java/com/examworkspace/browser/IncognitoExtensionScannerTest.java` — 10 tests: realistic Secure Preferences (protection.macs before settings), disabled/state/disable_reasons handling, name unescaping, System/Guest profile skipping, Preferences fallback, Secure-over-Preferences precedence, AI classification table
- `src/test/java/com/examworkspace/browser/BrowserExtensionLockdownTest.java` — 6 tests: policy key layout, marker/blocklist contract, engage/release idempotency + leave-rejoin cycles, dedicated-profile stability

**Modified**
- `src/main/java/com/examworkspace/browser/ManagedChromeLauncher.java` — `openSecureExamUrl()` now launches via `dedicatedExamProfile()`; one extra flag (`--disable-component-extensions-with-background-pages`); javadoc documenting the three defenses
- `src/main/java/com/examworkspace/monitor/StudentRoomMonitor.java` — engage/release hooks in `start()`/`stop()`, once-a-minute incognito-extension scan on the refresher thread, `flagIncognitoExtension()` escalation (same pipeline as `flag()`); also normalised the file's mixed CRLF/LF endings to LF
- `target/classes` + `target/exam-workspace-0.1.0.jar` — refreshed (a full `mvnw package` on Windows rebuilds the same)

## 16. Verified

- Full compile with JDK 25 (Temurin 25.0.5) through the project's own `mvnw`: all 76 main sources, 0 errors.
- Test suite before the change: **51 tests, 49 passed, 2 auto-skipped (headless screenshot tests), 0 failed.**
- Test suite after the change: **67 tests, 65 passed, the same 2 skipped, 0 failed** — no previous feature regressed; the 16 new tests all pass.
- Runtime logs confirmed the new code paths execute safely on a non-Windows machine (lockdown no-op, scanner returns empty, no exceptions).

## 17. Honest limits

- A Chromium browser that is **already running** when the lockdown appears picks up the policy at its next launch or periodic policy refresh (Chromium's standard behaviour); any browser started after the lockdown — including every managed exam window — is covered instantly. Layer C covers the gap by detection.
- The student could delete the HKCU policy values by hand if they could run regedit mid-exam — but regedit is not an allowed app, the taskbar is hidden and the Win key is swallowed, so there is no supported path to it; and Layer C still catches the resulting bypass.
- Firefox does not read Chromium policies (it is not covered by the managed launcher either); its extensions are not scanned yet. Chrome/Edge/Brave/Vivaldi/Opera/Chromium are covered.
- If the app is killed non-gracefully mid-exam, the extension block persists until the app runs again (any student join/leave heals it) — by the same trade-off the touchpad fix documented in section 12.


