package com.examworkspace.ui;

import com.examworkspace.model.Room;
import com.examworkspace.submission.SubmissionService;
import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Student-side exam answer panel: shows Answer.docx status and provides
 * Open Answer File and Submit Answer actions using a fixed path.
 */
public class SubmissionPanel extends VBox {

    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Room room;
    private final String displayName;
    private final String rollNumber;
    private final Path answerFile;

    private final Label fileStatusLabel = new Label("Checking Answer.docx\u2026");
    private final Label submissionStatusLabel = new Label("");
    private final Button openBtn = Ui.primaryButton("Open Answer File", Icons.FILE);
    private final Button submitBtn = new Button("Submit Answer", Icons.of(Icons.SEND, 14));

    private ScheduledExecutorService refresher;

    public SubmissionPanel(Room room, String displayName, String rollNumber) {
        this.room = room;
        this.displayName = displayName;
        this.rollNumber = rollNumber;
        this.answerFile = SubmissionService.getAnswerFilePath(room.roomCode(), displayName);

        buildUi();
        startFileStatusRefresh();
    }

    private void buildUi() {
        setSpacing(10);
        getStyleClass().add("submission-card");

        Label heading = new Label("Exam Answer Submission");
        heading.getStyleClass().add("panel-title");
        HBox headingRow = new HBox(8, Icons.of(Icons.EDIT_DOC, 16, "icon-accent"), heading);
        headingRow.setAlignment(Pos.CENTER_LEFT);

        Label info = new Label("Your answer file is saved at a fixed location. Open it below, write your answer, save it, then submit.");
        info.getStyleClass().add("panel-subtitle");
        info.setWrapText(true);

        Label pathLabel = new Label(answerFile.toString());
        pathLabel.getStyleClass().add("table-cell-mono");
        pathLabel.setWrapText(true);

        fileStatusLabel.getStyleClass().add("status-text-muted");

        openBtn.getStyleClass().add("sm");
        openBtn.setOnAction(e -> openAnswerFile());

        submitBtn.getStyleClass().addAll("success-soft", "sm");
        Motion.press(submitBtn);
        submitBtn.setOnAction(e -> submitAnswer());

        HBox btnRow = new HBox(10, openBtn, submitBtn);
        btnRow.setAlignment(Pos.CENTER_LEFT);

        submissionStatusLabel.getStyleClass().add("status-text-ok");
        submissionStatusLabel.setWrapText(true);

        Label notice = new Label("Ensure your teacher has allowed a word processor (e.g. Microsoft Word, LibreOffice) for this room, or opening the answer file will trigger a violation.");
        notice.setWrapText(true);
        notice.getStyleClass().add("status-text-warn");

        VBox noticeBox = new VBox(notice);
        noticeBox.getStyleClass().add("policy-banner-warn");

        getChildren().setAll(headingRow, info, pathLabel, fileStatusLabel, btnRow, submissionStatusLabel, noticeBox);
    }

    private static void setStatus(Label label, String text, String styleClass) {
        label.setText(text);
        label.getStyleClass().removeAll("status-text-ok", "status-text-warn", "status-text-bad", "status-text-info", "status-text-muted");
        label.getStyleClass().add(styleClass);
    }

    private void startFileStatusRefresh() {
        refresher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "submission-file-watcher");
            t.setDaemon(true);
            return t;
        });
        refresher.scheduleWithFixedDelay(this::refreshFileStatus, 0, 5, TimeUnit.SECONDS);
    }

    public void stopRefresh() {
        if (refresher != null) {
            refresher.shutdownNow();
            refresher = null;
        }
    }

    private void refreshFileStatus() {
        try {
            if (!Files.exists(answerFile)) {
                Platform.runLater(() -> setStatus(fileStatusLabel, "Answer.docx not found at the workspace folder.", "status-text-bad"));
                return;
            }
            long size = Files.size(answerFile);
            long modified = Files.getLastModifiedTime(answerFile).toMillis();
            String modTime = FILE_TIME.format(Instant.ofEpochMilli(modified));
            String statusText = "Answer.docx  \u2014  " + SubmissionService.formatSize(size) + "  \u2014  Last saved: " + modTime;
            Platform.runLater(() -> setStatus(fileStatusLabel, statusText, "status-text-ok"));
        } catch (IOException ex) {
            Platform.runLater(() -> setStatus(fileStatusLabel, "Could not read file status.", "status-text-bad"));
        }
    }

    private void openAnswerFile() {
        openBtn.setDisable(true);
        Thread worker = new Thread(() -> {
            try {
                SubmissionService.ensureExamFolder(room.roomCode(), displayName);
                File file = answerFile.toFile();
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(file);
                } else {
                    new ProcessBuilder("cmd", "/c", "start", "", file.getAbsolutePath()).start();
                }
                Platform.runLater(() -> Ui.toast(this, "Answer.docx opened \u2014 write your answer, save it, then click Submit.", true));
            } catch (IOException ex) {
                Platform.runLater(() -> Ui.toast(this, "Could not open Answer.docx: " + ex.getMessage(), false));
            } finally {
                Platform.runLater(() -> openBtn.setDisable(false));
            }
        }, "open-answer-file");
        worker.setDaemon(true);
        worker.start();
    }

    private void submitAnswer() {
        submitBtn.setDisable(true);
        setStatus(submissionStatusLabel, "Submitting\u2026", "status-text-info");

        Thread worker = new Thread(() -> {
            try {
                SubmissionService.submitAnswer(room.id(), displayName, rollNumber, answerFile);
                long now = System.currentTimeMillis();
                Platform.runLater(() -> {
                    setStatus(submissionStatusLabel, "Submitted successfully at "
                            + FILE_TIME.format(Instant.ofEpochMilli(now))
                            + "  (you may re-submit to overwrite)", "status-text-ok");
                    Ui.toast(this, "Answer submitted! The teacher can now see your file.", true);
                });
            } catch (IOException | IllegalArgumentException ex) {
                Platform.runLater(() -> {
                    setStatus(submissionStatusLabel, ex.getMessage(), "status-text-bad");
                    Ui.toast(this, "Submission failed: " + ex.getMessage(), false);
                });
            } catch (SQLException ex) {
                Platform.runLater(() -> {
                    setStatus(submissionStatusLabel, "Database error \u2014 check your connection and try again.", "status-text-bad");
                    Ui.toast(this, "Submission failed: DB error \u2014 " + ex.getMessage(), false);
                });
            } finally {
                Platform.runLater(() -> submitBtn.setDisable(false));
            }
        }, "submit-answer");
        worker.setDaemon(true);
        worker.start();
    }
}
