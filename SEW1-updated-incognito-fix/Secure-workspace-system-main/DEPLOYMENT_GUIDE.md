# Production Deployment Guide: Secure Workspace System

This guide explains how to package, distribute, and run the **Secure Workspace System** in a multi-PC environment (Teacher PC + multiple Student PCs).

---

## Architecture Overview

```
                      +-----------------------------+
                      |   Central PostgreSQL DB     |
                      | (Teacher PC / Lab / Cloud)  |
                      +--------------+--------------+
                                     |
               +---------------------+---------------------+
               |                                           |
    +----------v----------+                     +----------v----------+
    |     Teacher PC      |                     |    Student PC(s)    |
    | - ExamWorkspace App |                     | - ExamWorkspace App |
    | - Create Room       |                     | - Join Room         |
    | - Allowed Apps List |                     | - Foreground Monitor|
    | - Live Dashboard    |                     | - Violation Capturer|
    | - Remote Unlock     |                     | - Full Screen Lock  |
    +---------------------+                     +---------------------+
```

---

## 1. Packaging the Application

### Option 1: Shaded Fat JAR / JLink (Standard Deployment)
To build a distributable `.jar` package:

```powershell
.\mvnw.cmd clean package
```

### Option 2: Native Windows Executable (`.exe` / MSI Installer)
Since this is a JavaFX application targeting Windows PCs, you can generate a standalone `.msi` or `.exe` installer using `jpackage` (built into Java 21+):

```powershell
jpackage --name "ExamWorkspace" `
  --input target `
  --main-jar exam-workspace-0.1.0.jar `
  --main-class com.examworkspace.ExamWorkspaceApp `
  --type msi `
  --win-shortcut `
  --win-menu
```
*Benefits:* Students do not even need Java installed on their PCs; the runtime is bundled.

---

## 2. Deploying to Multiple PCs

### Step 1: Deploy & Start the Central Database
1. Designate a machine with a static IP (or cloud database e.g., Supabase / AWS RDS / Neon / On-Premise Teacher PC).
2. Follow the [PostgreSQL Setup Guide](POSTGRES_SETUP.md) to create the `examworkspace` database.
3. Verify network connectivity from a student PC using PowerShell:
   ```powershell
   Test-NetConnection -ComputerName <DB_SERVER_IP> -Port 5432
   ```

### Step 2: Teacher Setup
1. Copy the packaged application to the Teacher PC.
2. In the user home folder `C:\Users\<TeacherUsername>\.examworkspace\`, create `db.properties`:
   ```properties
   db.url=jdbc:postgresql://<DB_SERVER_IP>:5432/examworkspace
   db.user=examuser
   db.password=StrongPassword123!
   ```
3. Start the application:
   - Login / Register as a Teacher.
   - Create an Exam Room (e.g. `Math 101`, code `EW-MATH-001`, password `exam2026`).
   - Add Allowed Apps in the "Apps" tab (e.g., `Calculator`, `VS Code`, `IntelliJ IDEA`, `Word`).
   - Switch to the "Live Monitor" tab.

### Step 3: Student PCs Setup
1. Copy the packaged application to each Student PC.
2. Set the same `db.properties` in `C:\Users\<StudentUsername>\.examworkspace\`:
   ```properties
   db.url=jdbc:postgresql://<DB_SERVER_IP>:5432/examworkspace
   db.user=examuser
   db.password=StrongPassword123!
   ```
3. Start the application:
   - Select "Student".
   - Enter Room Code (`EW-MATH-001`), Room Password (`exam2026`), Roll Number, and Student Name.
   - Click "Join".

---

## 3. How the Monitoring & Lockout System Works in Production

1. **Active Window Tracking:**
   - Every 1 second, the student background thread invokes Windows native APIs (`User32.GetForegroundWindow` + `ProcessHandle`) to inspect the active window title and process name.
2. **Grace Period & Warning:**
   - If the student switches away from allowed apps (e.g., opens `Chrome`, `Discord`, `Notepad`), the student gets an immediate visual alert:
     > *"Chrome isn't approved for this room. Return to an allowed app within 5 seconds."*
3. **Screenshot & Violation Dispatch:**
   - If the unapproved app remains active after 5 seconds:
     1. High-speed multi-monitor screenshot is snapped using `java.awt.Robot` & downscaled to compact JPEG.
     2. A violation entry (with roll number, name, app name, path, and base64 screenshot) is saved directly into `room_violations`.
     3. The student's workspace enters full-lock mode: an opaque modal covers the entire window, blocking all inputs and displaying the reason for lockout and a one-time unlock code input field.
4. **Teacher Notification & Instant Remote Unlock:**
   - The Teacher's Live Monitor polls `room_violations` and `room_locks` every 2 seconds.
   - An audible beep sounds, a flashing red violation banner shows up, and the screenshot thumbnail appears in the log table.
   - The student appears under the **Locked Students** bar with their one-time code.
   - The Teacher can click the **Unlock** button directly on the dashboard, OR tell the student the 4-digit code verbally.
   - Once unlocked, the student's app detects the release within 1-2 seconds, automatically dismisses the lock overlay, and resumes exam mode.
