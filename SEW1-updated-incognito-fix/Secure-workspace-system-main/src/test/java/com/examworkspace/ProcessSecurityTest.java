package com.examworkspace;

import com.examworkspace.monitor.AllowedApp;
import com.examworkspace.monitor.ProcessSecurityValidator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ProcessSecurityTest {

    @Test
    void testAuthenticSystemAppNotImposter() {
        AllowedApp notepad = new AllowedApp("Notepad", "C:\\Windows\\System32\\notepad.exe", "EXECUTABLE", "notepad.exe");
        boolean isImposter = ProcessSecurityValidator.isRenamedImposter("notepad.exe", "C:\\Windows\\System32\\notepad.exe", notepad);
        assertFalse(isImposter, "Authentic System32 notepad.exe should not be flagged as an imposter");
    }

    @Test
    void testFakeSystemAppInDownloadsIsImposter() {
        AllowedApp notepad = new AllowedApp("Notepad", "C:\\Windows\\System32\\notepad.exe", "EXECUTABLE", "notepad.exe");
        boolean isImposter = ProcessSecurityValidator.isRenamedImposter("notepad.exe", "C:\\Users\\Student\\Downloads\\notepad.exe", notepad);
        assertTrue(isImposter, "Fake notepad.exe running from Downloads must be flagged as an imposter");
    }

    @Test
    void testFakeSystemAppInDesktopIsImposter() {
        AllowedApp calc = new AllowedApp("Calculator", "C:\\Windows\\System32\\calc.exe", "EXECUTABLE", "calc.exe");
        boolean isImposter = ProcessSecurityValidator.isRenamedImposter("calc.exe", "C:\\Users\\Student\\Desktop\\calc.exe", calc);
        assertTrue(isImposter, "Fake calc.exe running from Desktop must be flagged as an imposter");
    }

    @Test
    void testRenamedChromeDetectedAsImposter() {
        // If Chrome binary is renamed to whatsapp.exe, it must be detected as an imposter
        AllowedApp whatsapp = new AllowedApp("WhatsApp", "whatsapp.exe", "EXECUTABLE", "whatsapp.exe");
        String chromePath = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";
        if (new java.io.File(chromePath).exists()) {
            boolean isImposter = ProcessSecurityValidator.isRenamedImposter("whatsapp.exe", chromePath, whatsapp);
            assertTrue(isImposter, "Chrome binary renamed to whatsapp.exe must be flagged as an imposter");
        }
    }

    @Test
    void testAllowedAppMatching() {
        // App with .exe
        AllowedApp code = new AllowedApp("Visual Studio Code", "D:\\vs code\\Microsoft VS Code\\Code.exe", "EXECUTABLE", "code.exe");
        assertTrue(code.match("Code.exe", "D:\\vs code\\Microsoft VS Code\\Code.exe", "main.py - Visual Studio Code").isPresent());
        assertTrue(code.match("code", "", "").isPresent());

        // App matching by window title
        AllowedApp word = new AllowedApp("Word", "winword.exe", "APP_ID", null);
        assertTrue(word.match("winword.exe", "C:\\Program Files\\Microsoft Office\\root\\Office16\\WINWORD.EXE", "Document1 - Word").isPresent());

        // App matching by name
        AllowedApp chrome = new AllowedApp("Google Chrome", "Chrome", "APP_ID", null);
        assertTrue(chrome.match("chrome.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe", "New Tab - Google Chrome").isPresent());
    }
}
