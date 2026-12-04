package com.examworkspace.ide;

import com.examworkspace.db.Database;
import com.examworkspace.model.Room;
import com.examworkspace.model.Teacher;
import com.examworkspace.room.RoomService;
import com.examworkspace.submission.SubmissionService;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

public class CodeRunnerTest {

    @TempDir
    Path tempWorkDir;

    @Test
    void testJavaCompileAndRunWithStdinAndCustomClassName() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.JAVA).available(), "JDK not installed");
        String code = """
                import java.util.*;
                public class Solution {
                    public static void main(String[] args) {
                        Scanner sc = new Scanner(System.in);
                        int a = sc.nextInt();
                        int b = sc.nextInt();
                        System.out.println("SUM=" + (a + b));
                    }
                }
                """;
        assertEquals("Solution", CodeRunner.resolveJavaClassName(code));
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.JAVA, code, "17 25\n", tempWorkDir);
        assertTrue(res.succeeded(), "Expected success, stderr=" + res.stderr() + " err=" + res.errorMessage());
        assertEquals("SUM=42", res.stdout().trim());
    }

    @Test
    void testJavaCompileErrorReportedCleanly() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.JAVA).available(), "JDK not installed");
        String badCode = "public class Main { public static void main(String[] a) { int x = ; } }";
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.JAVA, badCode, "", tempWorkDir);
        assertFalse(res.compiled());
        assertFalse(res.succeeded());
        assertFalse(res.stderr().isBlank());
    }

    @Test
    void testPythonRunWithStdin() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.PYTHON).available(), "Python not installed");
        String code = """
                name = input().strip()
                print(f"HI:{name}")
                """;
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.PYTHON, code, "Keystone\n", tempWorkDir);
        assertTrue(res.succeeded(), "Expected success, stderr=" + res.stderr());
        assertEquals("HI:Keystone", res.stdout().trim());
    }

    @Test
    void testCRunWithStdin() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.C).available(), "GCC not installed");
        String code = """
                #include <stdio.h>
                int main(void) {
                    int n = 0;
                    scanf("%d", &n);
                    printf("DOUBLE=%d\\n", n * 2);
                    return 0;
                }
                """;
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.C, code, "21\n", tempWorkDir);
        assertTrue(res.succeeded(), "Expected success, stderr=" + res.stderr());
        assertEquals("DOUBLE=42", res.stdout().trim());
    }

    @Test
    void testCppRunWithStdin() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.CPP).available(), "G++ not installed");
        String code = """
                #include <iostream>
                using namespace std;
                int main() {
                    int a, b;
                    cin >> a >> b;
                    cout << "PROD=" << (a * b) << endl;
                    return 0;
                }
                """;
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.CPP, code, "6 7\n", tempWorkDir);
        assertTrue(res.succeeded(), "Expected success, stderr=" + res.stderr());
        assertEquals("PROD=42", res.stdout().trim());
    }

    @Test
    void testJavaScriptRunWithStdin() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.JAVASCRIPT).available(), "Node.js not installed");
        String code = """
                const fs = require("fs");
                const s = fs.readFileSync(0, "utf8").trim();
                console.log("JS:" + s.toUpperCase());
                """;
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.JAVASCRIPT, code, "exam\n", tempWorkDir);
        assertTrue(res.succeeded(), "Expected success, stderr=" + res.stderr());
        assertEquals("JS:EXAM", res.stdout().trim());
    }

    @Test
    void testInfiniteLoopTimesOutAndKillsProcess() {
        Assumptions.assumeTrue(CodeRunner.detect(CodeLanguage.PYTHON).available(), "Python not installed");
        String loop = "while True:\n    pass\n";
        long start = System.currentTimeMillis();
        CodeRunner.RunResult res = CodeRunner.run(CodeLanguage.PYTHON, loop, "", tempWorkDir, 2, new CodeRunner.RunHandle());
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(res.timedOut(), "Expected timeout");
        assertFalse(res.succeeded());
        assertTrue(elapsed < 6000, "Timeout took too long: " + elapsed + "ms");
    }

    @Test
    void testNativeCodeSubmissionPreviewAndZipExport() throws Exception {
        Path dbDir = Files.createTempDirectory("keystone-ide-sub-");
        System.setProperty("examworkspace.dataDir", dbDir.toAbsolutePath().toString());
        Database.initialize();
        try (var conn = Database.connect(); var ps = conn.prepareStatement(
                "MERGE INTO teachers (id, username, full_name, password_hash) KEY(id) VALUES (77, 'ide_prof', 'Prof IDE', 'hash')")) {
            ps.executeUpdate();
        }

        Teacher teacher = new Teacher(77L, "ide_prof", "Prof IDE");
        RoomService rooms = new RoomService(teacher);
        Room room = rooms.createRoom("Coding Exam", "CODE-101", "pass123",
                Instant.now(), Instant.now().plusSeconds(3600));

        String pySource = "print('Submitted Python Code')\n";
        SubmissionService.submitCodeAnswer(room.id(), "Alice", "R202", CodeLanguage.PYTHON, pySource, room.roomCode());

        var subs = SubmissionService.listSubmissions(room.id());
        assertEquals(1, subs.size());
        assertEquals("R202_Alice.py", SubmissionService.getSubmissionExportFileName(subs.getFirst()));

        String preview = SubmissionService.loadSubmissionText(subs.getFirst().id());
        assertEquals(pySource, preview);

        byte[] zip = SubmissionService.createSubmissionsZip(subs);
        try (var zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            var entry = zis.getNextEntry();
            assertNotNull(entry);
            assertEquals("R202_Alice.py", entry.getName());
        }

        SubmissionService.cleanupStudentLocalWorkspace(room.roomCode(), "Alice");
    }
}
