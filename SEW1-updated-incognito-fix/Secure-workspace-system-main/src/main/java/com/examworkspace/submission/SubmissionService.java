package com.examworkspace.submission;

import com.examworkspace.db.Database;
import com.examworkspace.ide.CodeLanguage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Manages the in-app secure exam answer workspace and submission lifecycle.
 * <p>
 * The fixed folder for each student is:
 * {@code ~/ExamWorkspace/room-{roomCode}/student-{safeDisplayName}/work/}
 * Containing temporary {@code Answer.docx} and {@code Answer.txt} draft backups,
 * which are automatically garbage-collected and wiped clean when the student leaves or logs out.
 * <p>
 * Submissions are stored directly in the shared PostgreSQL/H2 database.
 */
public final class SubmissionService {

    /** Maximum allowed file size for submission (50 MB). */
    public static final long MAX_FILE_BYTES = 50L * 1024 * 1024;

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter DATE_TIME_FMT =
            DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm:ss").withZone(ZoneId.systemDefault());

    private SubmissionService() {}

    // ── Folder / file helpers ────────────────────────────────────────────────

    public static Path getWorkDirPath(String roomCode, String displayName) {
        return Path.of(
                System.getProperty("user.home"),
                "ExamWorkspace",
                "room-" + sanitize(roomCode),
                "student-" + sanitize(displayName),
                "work");
    }

    public static Path getAnswerFilePath(String roomCode, String displayName) {
        return getWorkDirPath(roomCode, displayName).resolve("Answer.docx");
    }

    public static Path getDraftTextFilePath(String roomCode, String displayName) {
        return getWorkDirPath(roomCode, displayName).resolve("Answer.txt");
    }

    public static Path getCodeDraftPath(String roomCode, String displayName, CodeLanguage language) {
        return getWorkDirPath(roomCode, displayName).resolve("ide").resolve(language.defaultFileName());
    }

    public static void saveLocalCodeDraft(String roomCode, String studentName, CodeLanguage language, String code)
            throws IOException {
        Path file = getCodeDraftPath(roomCode, studentName, language);
        Files.createDirectories(file.getParent());
        Files.writeString(file, code == null ? "" : code, StandardCharsets.UTF_8);
    }

    public static String loadLocalCodeDraft(String roomCode, String studentName, CodeLanguage language) {
        try {
            Path file = getCodeDraftPath(roomCode, studentName, language);
            if (Files.exists(file)) {
                return Files.readString(file, StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Creates the workspace folder and a blank Answer.docx if they don't already exist.
     */
    public static void ensureExamFolder(String roomCode, String displayName) throws IOException {
        Path dir = getWorkDirPath(roomCode, displayName);
        Files.createDirectories(dir);
        Path docx = dir.resolve("Answer.docx");
        if (!Files.exists(docx)) {
            byte[] blank = createMinimalDocx();
            Files.write(docx, blank);
        }
    }

    /**
     * Saves a local draft as both Answer.txt and Answer.docx.
     */
    public static void saveLocalDraft(String roomCode, String studentName, String rollNumber, String content) throws IOException {
        Path dir = getWorkDirPath(roomCode, studentName);
        Files.createDirectories(dir);

        String text = content == null ? "" : content;
        Files.writeString(dir.resolve("Answer.txt"), text, StandardCharsets.UTF_8);

        byte[] docx = createDocxFromText("Exam Answer Sheet - Room " + roomCode, studentName, rollNumber, text);
        Files.write(dir.resolve("Answer.docx"), docx);
    }

    /**
     * Loads the local draft text if present.
     */
    public static String loadLocalDraft(String roomCode, String studentName) {
        try {
            Path txt = getDraftTextFilePath(roomCode, studentName);
            if (Files.exists(txt)) {
                return Files.readString(txt, StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    // ── Local Workspace Garbage Collection ───────────────────────────────────

    public static void deleteDirectoryRecursively(Path path) {
        if (path == null || !Files.exists(path)) return;
        try (var stream = Files.walk(path)) {
            stream.sorted(java.util.Comparator.reverseOrder())
                  .forEach(p -> {
                      try {
                          Files.deleteIfExists(p);
                      } catch (Exception ignored) {
                      }
                  });
        } catch (Exception ignored) {
        }
    }

    /**
     * Deletes the student's local workspace folder on the PC when they log off or leave the room.
     */
    public static void cleanupStudentLocalWorkspace(String roomCode, String displayName) {
        try {
            Path studentDir = Path.of(
                    System.getProperty("user.home"),
                    "ExamWorkspace",
                    "room-" + sanitize(roomCode),
                    "student-" + sanitize(displayName));
            deleteDirectoryRecursively(studentDir);

            Path roomDir = Path.of(System.getProperty("user.home"), "ExamWorkspace", "room-" + sanitize(roomCode));
            if (Files.exists(roomDir)) {
                try (var s = Files.list(roomDir)) {
                    if (s.findAny().isEmpty()) {
                        Files.deleteIfExists(roomDir);
                    }
                } catch (Exception ignored) {}
            }
            System.out.println("[SubmissionService] Cleaned up local workspace for: " + displayName);
        } catch (Exception ex) {
            System.err.println("[SubmissionService] Error cleaning workspace: " + ex.getMessage());
        }
    }

    /**
     * Cleans up all exam workspaces under ~/ExamWorkspace/ on student logout or exit.
     */
    public static void cleanupAllLocalWorkspaces() {
        try {
            Path root = Path.of(System.getProperty("user.home"), "ExamWorkspace");
            deleteDirectoryRecursively(root);
            System.out.println("[SubmissionService] Cleaned up all local exam workspaces.");
        } catch (Exception ignored) {}
    }

    // ── Naming & File Resolution ─────────────────────────────────────────────

    /**
     * Generates a descriptive filename for a submission formatted with the student's roll and name.
     * e.g. "101_John_Doe.docx" or "101.docx" or "John_Doe.docx".
     */
    public static String getSubmissionExportFileName(SubmissionRecord sub) {
        if (sub == null) return "Answer.docx";
        return getSubmissionExportFileName(sub.studentName(), sub.rollNumber(), sub.fileName());
    }

    public static String getSubmissionExportFileName(String studentName, String rollNumber, String originalFileName) {
        String roll = rollNumber == null ? "" : rollNumber.trim();
        String name = studentName == null ? "" : studentName.trim();
        String ext = ".docx";
        if (originalFileName != null && originalFileName.contains(".")) {
            ext = originalFileName.substring(originalFileName.lastIndexOf('.'));
        }

        String base;
        if (!roll.isEmpty() && !roll.equalsIgnoreCase(name)) {
            base = sanitize(roll) + "_" + sanitize(name);
        } else if (!roll.isEmpty()) {
            base = sanitize(roll);
        } else if (!name.isEmpty()) {
            base = sanitize(name);
        } else {
            base = "Submission";
        }
        return base + ext;
    }

    // ── Submission DB operations ─────────────────────────────────────────────

    /**
     * Submits written exam content directly to the database and syncs local files.
     */
    public static void submitTextAnswer(long roomId, String studentName, String rollNumber, String content, String roomCode)
            throws IOException, SQLException {
        String text = content == null ? "" : content;
        saveLocalDraft(roomCode, studentName, rollNumber, text);

        Path docxFile = getAnswerFilePath(roomCode, studentName);
        String customFileName = getSubmissionExportFileName(studentName, rollNumber, "Answer.docx");
        submitAnswer(roomId, studentName, rollNumber, docxFile, customFileName);
    }

    /**
     * Submits runnable source code directly to the database as a native source file
     * (e.g. {@code 2105042_Alice.java} or {@code 2105042_Alice.py}) and syncs the local draft.
     */
    public static void submitCodeAnswer(long roomId, String studentName, String rollNumber,
                                        CodeLanguage language, String code, String roomCode)
            throws IOException, SQLException {
        String source = code == null ? "" : code;
        saveLocalCodeDraft(roomCode, studentName, language, source);

        Path codeFile = getCodeDraftPath(roomCode, studentName, language);
        String customFileName = getSubmissionExportFileName(studentName, rollNumber, language.defaultFileName());
        submitAnswer(roomId, studentName, rollNumber, codeFile, customFileName);
    }

    public static void submitAnswer(long roomId, String studentName, String rollNumber, Path filePath)
            throws IOException, SQLException {
        submitAnswer(roomId, studentName, rollNumber, filePath, null);
    }

    /**
     * Reads Answer.docx from disk and stores it in the exam_submissions table.
     * Uses the customFileName if provided, or derives one from student's roll and name.
     */
    public static void submitAnswer(long roomId, String studentName, String rollNumber, Path filePath, String customFileName)
            throws IOException, SQLException {
        if (!Files.exists(filePath)) {
            throw new IOException("Answer file not found: " + filePath);
        }
        long size = Files.size(filePath);
        if (size > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File too large (" + (size / (1024 * 1024)) + " MB). Maximum is 50 MB.");
        }
        String lower = filePath.getFileName().toString().toLowerCase();
        if (!lower.endsWith(".docx") && !lower.endsWith(".pdf") && !lower.endsWith(".doc")
                && !CodeLanguage.isCodeExtension(lower)) {
            throw new IllegalArgumentException("Only .docx, .doc, .pdf, or supported source code files are accepted.");
        }
        byte[] bytes = Files.readAllBytes(filePath);
        String fileName = (customFileName != null && !customFileName.isBlank())
                ? customFileName
                : getSubmissionExportFileName(studentName, rollNumber, filePath.getFileName().toString());
        long now = Instant.now().toEpochMilli();

        try (Connection conn = Database.connect()) {
            String checkSql = "SELECT id, resubmitted_count FROM exam_submissions " +
                    "WHERE room_id = ? AND student_name = ?";
            try (PreparedStatement check = conn.prepareStatement(checkSql)) {
                check.setLong(1, roomId);
                check.setString(2, studentName);
                try (ResultSet rs = check.executeQuery()) {
                    if (rs.next()) {
                        long existingId = rs.getLong("id");
                        int resubCount = rs.getInt("resubmitted_count") + 1;
                        String updateSql = "UPDATE exam_submissions " +
                                "SET file_name = ?, file_bytes = ?, file_size = ?, submitted_at = ?, " +
                                "    resubmitted_count = ?, roll_number = ? " +
                                "WHERE id = ?";
                        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                            ps.setString(1, fileName);
                            ps.setBytes(2, bytes);
                            ps.setLong(3, size);
                            ps.setLong(4, now);
                            ps.setInt(5, resubCount);
                            ps.setString(6, rollNumber);
                            ps.setLong(7, existingId);
                            ps.executeUpdate();
                        }
                        System.out.println("[SubmissionService] Resubmission #" + resubCount
                                + " stored for student: " + studentName + " (" + fileName + ")");
                        return;
                    }
                }
            }
            String insertSql = "INSERT INTO exam_submissions " +
                    "(room_id, student_name, roll_number, file_name, file_bytes, file_size, submitted_at, resubmitted_count) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, 0)";
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                ps.setLong(1, roomId);
                ps.setString(2, studentName);
                ps.setString(3, rollNumber);
                ps.setString(4, fileName);
                ps.setBytes(5, bytes);
                ps.setLong(6, size);
                ps.setLong(7, now);
                ps.executeUpdate();
            }
            System.out.println("[SubmissionService] New submission stored for student: " + studentName + " (" + fileName + ")");
        }
    }

    /**
     * Returns all submissions for a room (for the teacher dashboard).
     */
    public static List<SubmissionRecord> listSubmissions(long roomId) throws SQLException {
        String sql = "SELECT id, student_name, roll_number, file_name, file_size, submitted_at, resubmitted_count " +
                "FROM exam_submissions WHERE room_id = ? ORDER BY submitted_at DESC";
        List<SubmissionRecord> result = new ArrayList<>();
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, roomId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new SubmissionRecord(
                            rs.getLong("id"),
                            rs.getString("student_name"),
                            rs.getString("roll_number"),
                            rs.getString("file_name"),
                            rs.getLong("file_size"),
                            rs.getLong("submitted_at"),
                            rs.getInt("resubmitted_count")));
                }
            }
        }
        return result;
    }

    /**
     * Downloads the submission bytes for a specific submission ID.
     */
    public static byte[] downloadSubmission(long submissionId) throws SQLException {
        String sql = "SELECT file_bytes FROM exam_submissions WHERE id = ?";
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, submissionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getBytes("file_bytes");
                }
            }
        }
        throw new SQLException("Submission not found: id=" + submissionId);
    }

    /**
     * Packages all room submissions into a single ZIP archive, naming each document
     * with the student's roll number and name.
     */
    public static byte[] createSubmissionsZip(List<SubmissionRecord> submissions) throws IOException, SQLException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Set<String> usedNames = new HashSet<>();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (SubmissionRecord sub : submissions) {
                byte[] fileData = downloadSubmission(sub.id());
                String baseName = getSubmissionExportFileName(sub);

                String entryName = baseName;
                int counter = 2;
                int dotIdx = baseName.lastIndexOf('.');
                String prefix = dotIdx > 0 ? baseName.substring(0, dotIdx) : baseName;
                String ext = dotIdx > 0 ? baseName.substring(dotIdx) : ".docx";
                while (usedNames.contains(entryName.toLowerCase(Locale.ROOT))) {
                    entryName = prefix + "_" + counter + ext;
                    counter++;
                }
                usedNames.add(entryName.toLowerCase(Locale.ROOT));

                zos.putNextEntry(new ZipEntry(entryName));
                zos.write(fileData);
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    /**
     * Extracts text content from a submission for preview in the teacher dashboard.
     * Supports both OOXML (.docx) documents and plain UTF-8 source code files.
     */
    public static String loadSubmissionText(long submissionId) {
        try {
            byte[] bytes = downloadSubmission(submissionId);
            if (bytes == null || bytes.length == 0) {
                return "";
            }
            boolean isZip = bytes.length >= 4
                    && bytes[0] == 0x50 && bytes[1] == 0x4B
                    && bytes[2] == 0x03 && bytes[3] == 0x04;
            return isZip ? extractTextFromDocxBytes(bytes) : new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "Unable to extract preview: " + ex.getMessage();
        }
    }

    public static String extractTextFromDocxBytes(byte[] docxBytes) {
        if (docxBytes == null || docxBytes.length == 0) return "";
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docxBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    String xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    StringBuilder sb = new StringBuilder();
                    Pattern pPattern = Pattern.compile("<w:p[ >](.*?)</w:p>");
                    Pattern tPattern = Pattern.compile("<w:t[^>]*>(.*?)</w:t>");
                    Matcher pMatcher = pPattern.matcher(xml);
                    while (pMatcher.find()) {
                        String pContent = pMatcher.group(1);
                        Matcher tMatcher = tPattern.matcher(pContent);
                        StringBuilder pText = new StringBuilder();
                        while (tMatcher.find()) {
                            pText.append(unescapeXml(tMatcher.group(1)));
                        }
                        sb.append(pText).append("\n");
                    }
                    return sb.toString().trim();
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    // ── DOCX Generation ──────────────────────────────────────────────────────

    /**
     * Creates a minimal valid OOXML (.docx) byte array containing "Answer Sheet".
     */
    public static byte[] createMinimalDocx() throws IOException {
        return createDocxFromText("Answer Sheet", "Student", "", "");
    }

    /**
     * Generates a fully formatted, valid OpenXML (.docx) document from raw text.
     */
    public static byte[] createDocxFromText(String examTitle, String studentName, String rollNumber, String content) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos)) {
            // [Content_Types].xml
            addZipEntry(zip, "[Content_Types].xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
                    "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">\n" +
                    "  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>\n" +
                    "  <Default Extension=\"xml\" ContentType=\"application/xml\"/>\n" +
                    "  <Override PartName=\"/word/document.xml\"\n" +
                    "    ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>\n" +
                    "</Types>");

            // _rels/.rels
            addZipEntry(zip, "_rels/.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">\n" +
                    "  <Relationship Id=\"rId1\"\n" +
                    "    Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\"\n" +
                    "    Target=\"word/document.xml\"/>\n" +
                    "</Relationships>");

            // word/_rels/document.xml.rels
            addZipEntry(zip, "word/_rels/document.xml.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">\n" +
                    "</Relationships>");

            // word/document.xml
            StringBuilder docXml = new StringBuilder();
            docXml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
            docXml.append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">\n");
            docXml.append("  <w:body>\n");

            // Title
            docXml.append("    <w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>");
            docXml.append("<w:r><w:rPr><w:b/><w:sz w:val=\"36\"/></w:rPr><w:t>")
                    .append(escapeXml(examTitle)).append("</w:t></w:r></w:p>\n");

            // Metadata banner
            String meta = "Student: " + (studentName == null ? "N/A" : studentName)
                    + (rollNumber != null && !rollNumber.isBlank() ? "  |  Roll: " + rollNumber : "")
                    + "  |  Date: " + DATE_TIME_FMT.format(Instant.now());
            docXml.append("    <w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>");
            docXml.append("<w:r><w:rPr><w:i/><w:color w:val=\"555555\"/><w:sz w:val=\"20\"/></w:rPr><w:t>")
                    .append(escapeXml(meta)).append("</w:t></w:r></w:p>\n");

            // Separator spacing
            docXml.append("    <w:p><w:r><w:t></w:t></w:r></w:p>\n");

            // Body paragraphs
            String bodyText = content == null ? "" : content;
            String[] lines = bodyText.split("\r?\n", -1);
            for (String line : lines) {
                docXml.append("    <w:p><w:r><w:rPr><w:sz w:val=\"24\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(escapeXml(line))
                        .append("</w:t></w:r></w:p>\n");
            }

            docXml.append("  </w:body>\n");
            docXml.append("</w:document>");

            addZipEntry(zip, "word/document.xml", docXml.toString());
        }
        return baos.toByteArray();
    }

    private static void addZipEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        zip.write(bytes, 0, bytes.length);
        zip.closeEntry();
    }

    private static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String unescapeXml(String s) {
        if (s == null) return "";
        return s.replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&gt;", ">")
                .replace("&lt;", "<")
                .replace("&amp;", "&");
    }

    // ── Utilities ────────────────────────────────────────────────────────────

    public static String sanitize(String input) {
        if (input == null) return "unknown";
        return input.replaceAll("[^a-zA-Z0-9_\\-]", "_").replaceAll("_+", "_");
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }

    public static String formatTime(long epochMillis) {
        return TIME_FMT.format(Instant.ofEpochMilli(epochMillis));
    }

    // ── Record ───────────────────────────────────────────────────────────────

    public record SubmissionRecord(
            long id,
            String studentName,
            String rollNumber,
            String fileName,
            long fileSize,
            long submittedAt,
            int resubmittedCount) {}
}
