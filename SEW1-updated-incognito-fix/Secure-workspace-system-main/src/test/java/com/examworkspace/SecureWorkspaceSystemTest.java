package com.examworkspace;

import com.examworkspace.db.Database;
import com.examworkspace.model.Room;
import com.examworkspace.model.RoomMember;
import com.examworkspace.model.Student;
import com.examworkspace.model.Teacher;
import com.examworkspace.monitor.ScreenshotCapture;
import com.examworkspace.monitor.ViolationStore;
import com.examworkspace.room.RoomService;
import com.examworkspace.room.StudentRoomService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class SecureWorkspaceSystemTest {

    @BeforeAll
    static void setup() throws Exception {
        Path tempDir = Files.createTempDirectory("ew-test-");
        System.setProperty("examworkspace.dataDir", tempDir.toAbsolutePath().toString());
        Database.initialize();
        try (var conn = Database.connect(); var ps = conn.prepareStatement(
                "INSERT INTO teachers (id, username, full_name, password_hash) VALUES (1, 'prof_smith', 'Professor Smith', 'hash')")) {
            ps.executeUpdate();
        }
    }

    @Test
    void testGuestStudentJoinAndLiveRosterRules() throws Exception {
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Math 101", "EW-TEST-ROOM", "pass123", start, end);

        StudentRoomService studentService = new StudentRoomService();

        // 1. Guest joins with input username "Alice"
        Student guestStudent = new Student(0L, "Alice", "Alice");
        studentService.join(room.id(), "pass123", "", "Alice", guestStudent);

        // Verify teacher sees Alice as live
        List<RoomMember> live1 = roomService.listMembers(room);
        assertEquals(1, live1.size());
        assertEquals("Alice", live1.get(0).displayName());
        assertNull(live1.get(0).leftAt());

        // 2. No two students can have the same name in the room
        Student impostor = new Student(2L, "impostor", "Alice");
        assertThrows(RoomService.RoomException.class, () -> {
            studentService.join(room.id(), "pass123", "ROLL999", "Alice", impostor);
        });

        // 3. Student Alice leaves
        studentService.leave(room.id());

        // Verify teacher does NOT see past student (only live students shown)
        List<RoomMember> live2 = roomService.listMembers(room);
        assertTrue(live2.isEmpty(), "Past students who left must not be shown to teacher");

        // 4. Same student can enter multiple times (Alice rejoins)
        studentService.join(room.id(), "pass123", "", "Alice", guestStudent);

        // Verify teacher sees Alice again as live
        List<RoomMember> live3 = roomService.listMembers(room);
        assertEquals(1, live3.size());
        assertEquals("Alice", live3.get(0).displayName());
        assertNull(live3.get(0).leftAt());

        // 5. Another guest joins with a name containing spaces (e.g. "John Doe")
        Student john = new Student(0L, "John Doe", "John Doe");
        studentService.join(room.id(), "pass123", "", "John Doe", john);

        List<RoomMember> live4 = roomService.listMembers(room);
        assertEquals(2, live4.size());
        assertTrue(live4.stream().anyMatch(m -> m.displayName().equals("John Doe")));

        // 6. Test leaving and re-entering multiple times
        studentService.leave(room.id());
        List<RoomMember> live5 = roomService.listMembers(room);
        assertEquals(1, live5.size(), "Only Alice should remain live after John leaves");

        studentService.join(room.id(), "pass123", "", "John Doe", john);
        List<RoomMember> live6 = roomService.listMembers(room);
        assertEquals(2, live6.size(), "John Doe should be live again after re-entering");
    }

    @Test
    void testScreenshotCaptureAndViolationReporting() throws Exception {
        // Screen capture needs a real display (java.awt.Robot); on CI/headless
        // machines this test is skipped instead of failing for the wrong reason.
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "Screen capture needs a display");
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Physics 201", "EW-PHYS-ROOM", "pass123", start, end);

        // Test screenshot capture
        String base64 = ScreenshotCapture.captureBase64();
        assertNotNull(base64, "Screenshot base64 should not be null on Windows");
        assertTrue(base64.length() > 50, "Screenshot should contain base64 PNG data");

        // Test recording violation with screenshot
        long roomId = room.id();
        ViolationStore.record(roomId, null, "Alice", "Alice", "notepad.exe", "C:\\Windows\\notepad.exe", base64);

        List<ViolationStore.Violation> list = ViolationStore.listAfter(roomId, 0);
        assertEquals(1, list.size());
        ViolationStore.Violation v = list.get(0);
        assertEquals("Alice", v.studentName());
        assertEquals("Alice", v.studentLabel());
        assertEquals("notepad.exe", v.detectedApp());
        assertEquals(base64, v.screenshotBase64());

        // Verify base64 decodes to valid image
        byte[] imgBytes = java.util.Base64.getDecoder().decode(v.screenshotBase64());
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(imgBytes));
        assertNotNull(img, "Decoded screenshot should be a valid BufferedImage");
        assertTrue(img.getWidth() > 0 && img.getHeight() > 0, "Screenshot should have positive dimensions");
    }

    @Test
    void testConcurrentPerformanceAndSpeed() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "Screen capture needs a display");
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Speed Test Room", "EW-SPEED-ROOM", "pass123", start, end);

        // Measure screenshot capture speed
        long t0 = System.currentTimeMillis();
        String base64 = ScreenshotCapture.captureBase64();
        long elapsed = System.currentTimeMillis() - t0;
        assertNotNull(base64);
        System.out.println("Screenshot capture elapsed time: " + elapsed + " ms, size: " + (base64.length() / 1024) + " KB");
        // Must complete very quickly (under 1 second), not 60 seconds
        assertTrue(elapsed < 1500, "Screenshot capture took too long: " + elapsed + " ms");
        assertTrue(base64.length() < 500_000, "Screenshot payload is too large: " + base64.length() + " chars");

        // Concurrent reads & writes
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.concurrent.atomic.AtomicInteger errors = new java.util.concurrent.atomic.AtomicInteger();
        int tasks = 20;
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(tasks);

        for (int i = 0; i < tasks; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    if (idx % 2 == 0) {
                        ViolationStore.record(room.id(), null, "Student" + idx, "Student" + idx, "calc.exe", "C:\\calc.exe", base64);
                    } else {
                        ViolationStore.listAfter(room.id(), 0);
                        roomService.listMembers(room);
                        roomService.listApps(room);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    errors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(10, java.util.concurrent.TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(0, errors.get(), "Concurrent DB operations failed");
    }

    @Test
    void testLockAndUnlockWorkflow() throws Exception {
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Lock Test Room", "EW-LOCK-ROOM", "pass123", start, end);

        String studentName = "Charlie Brown";

        // Verify initial state: not locked
        assertFalse(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));

        // 1. Lock the student
        String unlockCode = com.examworkspace.monitor.LockStore.lock(room.id(), studentName, "cmd.exe");
        assertNotNull(unlockCode);
        assertTrue(unlockCode.length() >= 4);
        assertTrue(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));

        // 2. Teacher listing locked students
        List<com.examworkspace.monitor.LockStore.LockedStudent> lockedList = com.examworkspace.monitor.LockStore.list(room.id());
        assertEquals(1, lockedList.size());
        assertEquals(studentName, lockedList.get(0).studentName());
        assertEquals(unlockCode, lockedList.get(0).unlockCode());
        assertEquals("cmd.exe", lockedList.get(0).reason());

        // 3. Student tries unlocking with wrong code -> fails
        boolean wrongCodeResult = com.examworkspace.monitor.LockStore.tryUnlockWithCode(room.id(), studentName, "WRONGCODE");
        assertFalse(wrongCodeResult);
        assertTrue(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));

        // 4. Student tries unlocking with correct code -> succeeds
        boolean correctCodeResult = com.examworkspace.monitor.LockStore.tryUnlockWithCode(room.id(), studentName, unlockCode);
        assertTrue(correctCodeResult);
        assertFalse(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));

        // 5. Teacher direct remote unlock
        com.examworkspace.monitor.LockStore.lock(room.id(), studentName, "powershell.exe");
        assertTrue(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));
        boolean teacherUnlocked = com.examworkspace.monitor.LockStore.unlock(room.id(), studentName);
        assertTrue(teacherUnlocked);
        assertFalse(com.examworkspace.monitor.LockStore.isLocked(room.id(), studentName));
    }

    @Test
    void testSystemUiAndAlertsExemptFromViolation() {
        // Wi-Fi and Network connections must NOT be flagged as violations
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "SystemSettings.exe", "C:\\Windows\\ImmersiveControlPanel\\SystemSettings.exe", "Settings"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "CredentialUIBroker.exe", "C:\\Windows\\System32\\CredentialUIBroker.exe", "Windows Security"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "van.exe", "C:\\Windows\\System32\\van.exe", "Network"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "rundll32.exe", "C:\\Windows\\System32\\rundll32.exe", "Network Connections"));

        // Low Battery alerts & Power popups must NOT be flagged as violations
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "HPBatteryAlert.exe", "C:\\Program Files\\HP\\HPBatteryAlert.exe", "HP Battery Alert"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "explorer.exe", "C:\\Windows\\explorer.exe", "Low Battery"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "ApplicationFrameHost.exe", "C:\\Windows\\System32\\ApplicationFrameHost.exe", "Power & battery"));

        // Windows Shell UI (taskbar, notifications, action center, volume)
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "ShellExperienceHost.exe", "C:\\Windows\\SystemApps\\ShellExperienceHost.exe", "Quick settings"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "NotificationHost.exe", "C:\\Windows\\System32\\NotificationHost.exe", "Notification"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "sndvol.exe", "C:\\Windows\\System32\\sndvol.exe", "Volume"));

        // Cheating apps must STILL be recognized as violations (not system UI)
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "chrome.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe", "Google Chrome"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "firefox.exe", "C:\\Program Files\\Mozilla Firefox\\firefox.exe", "Mozilla Firefox"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "discord.exe", "C:\\Users\\User\\AppData\\Local\\Discord\\app.exe", "Discord"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isSystemUiOrAlert(
                "python.exe", "C:\\Python311\\python.exe", "Command Prompt"));
    }

    @Test
    void testHeartbeatPresenceAndSuddenAppStopRejoin() throws Exception {
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Heartbeat Room", "EW-HB-ROOM", "pass123", start, end);

        StudentRoomService studentService = new StudentRoomService();
        Student student = new Student(0L, "Bob", "Bob");

        // 1. Bob joins
        studentService.join(room.id(), "pass123", "B101", "Bob", student);
        assertEquals(1, roomService.listMembers(room).size());

        // 2. Bob sends heartbeat
        studentService.heartbeat(room.id(), "Bob");
        assertEquals(1, roomService.listMembers(room).size());

        // 3. Bob kills the app (no leave called). Manually age his last_seen_at in DB
        try (var conn = Database.connect();
             var ps = conn.prepareStatement("UPDATE room_members SET last_seen_at = ? WHERE room_id = ? AND display_name = 'Bob'")) {
            ps.setLong(1, System.currentTimeMillis() - 15000); // 15 seconds ago
            ps.setLong(2, room.id());
            ps.executeUpdate();
        }

        // 4. Teacher's listMembers detects Bob timed out and automatically marks him left
        List<RoomMember> liveMembers = roomService.listMembers(room);
        assertTrue(liveMembers.isEmpty(), "Timed out student must not be shown live");

        // 5. Bob restarts app and rejoins with same name -> must SUCCEED!
        assertDoesNotThrow(() -> {
            studentService.join(room.id(), "pass123", "B101", "Bob", student);
        });
        assertEquals(1, roomService.listMembers(room).size());
    }

    @Test
    void testOfflineViolationQueueAndDrain() throws Exception {
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Instant start = Instant.now().plusSeconds(2);
        Instant end = start.plusSeconds(3600);
        Room room = roomService.createRoom("Offline Queue Room", "EW-OFL-ROOM", "pass123", start, end);

        long timestamp = System.currentTimeMillis() - 60000;
        String mockScreenshot = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

        // 1. Enqueue violation when offline
        com.examworkspace.monitor.OfflineViolationQueue.enqueue(
                room.id(), null, "ROLL-OFF-1", "Dave Offline", "cheat_app.exe", "C:\\cheat_app.exe", mockScreenshot);

        assertTrue(Files.exists(com.examworkspace.monitor.OfflineViolationQueue.queueDir()));

        // 2. Drain queue to database
        com.examworkspace.monitor.OfflineViolationQueue.drainPending();

        // 3. Verify teacher sees the violation in ViolationStore
        List<com.examworkspace.monitor.ViolationStore.Violation> list =
                com.examworkspace.monitor.ViolationStore.listAfter(room.id(), 0);
        assertFalse(list.isEmpty());
        com.examworkspace.monitor.ViolationStore.Violation v = list.get(list.size() - 1);
        assertEquals("Dave Offline", v.studentName());
        assertEquals("cheat_app.exe", v.detectedApp());
        assertEquals(mockScreenshot, v.screenshotBase64());
    }

    @Test
    void testOfflineLockAndDeskPasswordUnlock() {
        long roomId = 9999L;
        String student = "Eve Offline";

        // Local lock state
        com.examworkspace.monitor.LockStore.setLocalLock(roomId, student, "CODE88");
        assertTrue(com.examworkspace.monitor.LockStore.hasLocalLock(roomId, student));

        // Wrong code fails
        assertFalse(com.examworkspace.monitor.LockStore.checkLocalUnlockCode(roomId, student, "WRONG"));
        assertTrue(com.examworkspace.monitor.LockStore.hasLocalLock(roomId, student));

        // Correct code succeeds
        assertTrue(com.examworkspace.monitor.LockStore.checkLocalUnlockCode(roomId, student, "CODE88"));
        com.examworkspace.monitor.LockStore.clearLocalLock(roomId, student);
        assertFalse(com.examworkspace.monitor.LockStore.hasLocalLock(roomId, student));
    }

    @Test
    void testOfflineUrlPolicyCaching() throws Exception {
        long roomId = 8888L;
        com.examworkspace.browser.UrlAllowlistPolicy policy =
                new com.examworkspace.browser.UrlAllowlistPolicy(true, true, true,
                        com.examworkspace.browser.UrlAllowlistPolicy.parseFriendly("example.com\nwikipedia.org"));

        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Room room = roomService.createRoom("Cache Room", "EW-CACHE", "p123", Instant.now(), Instant.now().plusSeconds(3600));

        com.examworkspace.room.RoomUrlPolicyService.savePolicy(room, policy);

        // Load policy: cached and retrievable even if offline
        com.examworkspace.browser.UrlAllowlistPolicy loaded = com.examworkspace.room.RoomUrlPolicyService.loadPolicy(room.id());
        assertTrue(loaded.enabled());
        assertEquals(2, loaded.rules().size());
    }

    @Test
    void testExamAnswerDocxGenerationAndSubmission() throws Exception {
        Teacher teacher = new Teacher(1L, "prof_smith", "Professor Smith");
        RoomService roomService = new RoomService(teacher);
        Room room = roomService.createRoom("Submission Room", "EW-SUBM", "p123", Instant.now(), Instant.now().plusSeconds(3600));

        String answerText = "--- Question 1 ---\nThis is my secure in-app answer.\n\n--- Question 2 ---\nNo external Word needed.";
        byte[] docx = com.examworkspace.submission.SubmissionService.createDocxFromText("Midterm Exam", "Alice", "R101", answerText);
        assertNotNull(docx);
        assertTrue(docx.length > 500);

        // Verify text round-trip extraction
        String extracted = com.examworkspace.submission.SubmissionService.extractTextFromDocxBytes(docx);
        assertTrue(extracted.contains("This is my secure in-app answer."));
        assertTrue(extracted.contains("No external Word needed."));

        // Submit via service
        com.examworkspace.submission.SubmissionService.submitTextAnswer(room.id(), "Alice", "R101", answerText, room.roomCode());
        var subs = com.examworkspace.submission.SubmissionService.listSubmissions(room.id());
        assertEquals(1, subs.size());
        assertEquals("Alice", subs.get(0).studentName());
        assertEquals(0, subs.get(0).resubmittedCount());

        // Re-submit update
        String updated = answerText + "\nUpdated answer.";
        com.examworkspace.submission.SubmissionService.submitTextAnswer(room.id(), "Alice", "R101", updated, room.roomCode());
        subs = com.examworkspace.submission.SubmissionService.listSubmissions(room.id());
        assertEquals(1, subs.size());
        assertEquals(1, subs.get(0).resubmittedCount());

        // Verify export file name is based on student roll
        String exportName = com.examworkspace.submission.SubmissionService.getSubmissionExportFileName(subs.get(0));
        assertEquals("R101_Alice.docx", exportName);

        // Verify Download All ZIP generation
        byte[] zipBytes = com.examworkspace.submission.SubmissionService.createSubmissionsZip(subs);
        assertNotNull(zipBytes);
        assertTrue(zipBytes.length > 500);

        // Verify ZIP contains the student's roll-named file
        try (var zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            var entry = zis.getNextEntry();
            assertNotNull(entry);
            assertEquals("R101_Alice.docx", entry.getName());
        }

        // Verify local workspace draft cleanup / garbage collection
        var draftPath = com.examworkspace.submission.SubmissionService.getAnswerFilePath(room.roomCode(), "Alice");
        assertTrue(java.nio.file.Files.exists(draftPath));
        com.examworkspace.submission.SubmissionService.cleanupStudentLocalWorkspace(room.roomCode(), "Alice");
        assertFalse(java.nio.file.Files.exists(draftPath));
    }

    @Test
    void testBrowserAiAndExtensionDetection() throws Exception {
        // Disallowed AI and extension titles
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Ask Gemini"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Google Gemini"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Gemini in Chrome"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Gemini - Google Chrome"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Microsoft Copilot"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Copilot in Edge"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("ChatGPT - OpenAi"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Claude.ai Assistant"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Developer Tools - https://example.com"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("chrome-extension://abcdefghijklm/popup.html"));
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Edge Side panel - Copilot"));

        // Allowed academic / benign window titles with common terms
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Project Gemini - Wikipedia"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Gemini Space Program History"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Introduction to Computer Science - Coursera"));
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtensionTitle("Wikipedia, the free encyclopedia"));

        // ActiveProcess check
        var aiProc = new com.examworkspace.monitor.ForegroundMonitor.ActiveProcess("chrome.exe", "C:\\Chrome\\chrome.exe", 1234, "Ask Gemini", "Chrome_WidgetWin_1");
        assertTrue(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtension(aiProc));

        var benignProc = new com.examworkspace.monitor.ForegroundMonitor.ActiveProcess("chrome.exe", "C:\\Chrome\\chrome.exe", 1234, "Project Gemini - Wikipedia", "Chrome_WidgetWin_1");
        assertFalse(com.examworkspace.monitor.StudentRoomMonitor.isDisallowedBrowserAiOrExtension(benignProc));

        // Database clock sync test (currentDbTime returns valid time across all nodes)
        try (var conn = Database.connect()) {
            long dbTime = Database.currentDbTime(conn);
            long sysTime = System.currentTimeMillis();
            assertTrue(dbTime > 0);
            assertTrue(Math.abs(dbTime - sysTime) < 5000, "DB time should closely track host clock");
        }
    }
}
