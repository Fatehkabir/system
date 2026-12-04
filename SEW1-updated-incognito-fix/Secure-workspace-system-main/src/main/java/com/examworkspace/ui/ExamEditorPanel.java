package com.examworkspace.ui;

import com.examworkspace.model.Room;
import com.examworkspace.submission.SubmissionService;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Built-in in-app secure exam answer sheet and multi-language Code IDE.
 * Students switch seamlessly between Written Answer (.docx) and Code IDE (Java/Python/C/C++/JS)
 * inside the locked workspace without launching external tools.
 */
public class ExamEditorPanel extends VBox {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Room room;
    private final String studentName;
    private final String rollNumber;

    private final SegmentedTabs modeTabs = new SegmentedTabs();
    private final StackPane modeContentHost = new StackPane();

    private final VBox writtenArea = new VBox(10);
    private final TextArea editor = new TextArea();
    private final Label wordCountLabel = new Label("Words: 0  \u00b7  Characters: 0");
    private final Label autoSaveLabel = new Label("Draft ready");
    private final Label submissionStatus = new Label();

    private final Button saveDraftBtn = new Button("Save Draft", Icons.of(Icons.SAVE, 14));
    private final Button submitBtn = new Button("Submit Exam Answer", Icons.of(Icons.SEND, 14, "icon-on-accent"));
    private final Button addSectionBtn = new Button("Question Header", Icons.of(Icons.PLUS, 14));
    private final Button clearBtn = new Button("Clear", Icons.of(Icons.TRASH, 14));

    private final CodeIdePane codeIdePane;

    private volatile boolean isDirty = false;
    private ScheduledExecutorService autoSaveScheduler;

    public ExamEditorPanel(Room room, String studentName, String rollNumber) {
        this.room = room;
        this.studentName = studentName;
        this.rollNumber = rollNumber == null ? "" : rollNumber;
        this.codeIdePane = new CodeIdePane(room, studentName, this.rollNumber);

        setSpacing(12);
        getStyleClass().add("editor-card");

        buildHeader();
        buildWrittenMode();

        modeContentHost.getChildren().setAll(writtenArea);
        VBox.setVgrow(modeContentHost, Priority.ALWAYS);
        getChildren().add(modeContentHost);

        loadInitialContent();
        startAutoSaveScheduler();
    }

    private void buildHeader() {
        Label title = new Label("Answer Sheet & Code IDE");
        title.getStyleClass().add("panel-title");

        String rollText = rollNumber.isBlank() || rollNumber.equals(studentName) ? "" : "  \u00b7  Roll: " + rollNumber;
        Label studentChip = new Label(studentName + rollText);
        studentChip.getStyleClass().addAll("chip", "chip-accent");

        HBox left = new HBox(10, Icons.of(Icons.EDIT_DOC, 17, "icon-accent"), title, studentChip);
        left.setAlignment(Pos.CENTER_LEFT);

        modeTabs.addTab("written", "Written Answer", Icons.EDIT_DOC);
        modeTabs.addTab("ide", "Code IDE", Icons.CODE);
        modeTabs.setOnSelect((idx, dir) -> {
            Node target = (idx == 1) ? codeIdePane : writtenArea;
            modeContentHost.getChildren().setAll(target);
            Motion.tabSwitch(target, dir);
        });

        HBox topBar = new HBox(12, left, Ui.spacer(), modeTabs);
        topBar.setAlignment(Pos.CENTER_LEFT);

        getChildren().add(topBar);
    }

    private void buildWrittenMode() {
        autoSaveLabel.getStyleClass().add("status-text-muted");
        wordCountLabel.getStyleClass().add("table-cell-mono");
        HBox statsRow = new HBox(12, autoSaveLabel, Ui.spacer(), wordCountLabel);
        statsRow.setAlignment(Pos.CENTER_LEFT);

        editor.setWrapText(true);
        editor.setPromptText("Type your exam answers here...\n\nExample:\n--- Question 1 ---\nYour answer here...\n\n--- Question 2 ---\nYour answer here...");
        editor.getStyleClass().add("editor-textarea");
        VBox.setVgrow(editor, Priority.ALWAYS);

        editor.textProperty().addListener((obs, oldText, newText) -> {
            isDirty = true;
            updateStats(newText);
            setStatusStyle(autoSaveLabel, "Unsaved changes", "status-text-warn");
        });

        addSectionBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(addSectionBtn);
        addSectionBtn.setOnAction(e -> insertQuestionHeader());

        clearBtn.getStyleClass().addAll("danger", "sm");
        Motion.press(clearBtn);
        clearBtn.setOnAction(e -> confirmClear());

        saveDraftBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(saveDraftBtn);
        saveDraftBtn.setOnAction(e -> saveDraftNow(true));

        submitBtn.getStyleClass().addAll("success-solid", "sm");
        Motion.press(submitBtn);
        submitBtn.setOnAction(e -> confirmSubmit());

        submissionStatus.setWrapText(true);
        submissionStatus.setVisible(false);
        submissionStatus.setManaged(false);

        HBox actions = new HBox(8, addSectionBtn, clearBtn, Ui.spacer(), saveDraftBtn, submitBtn);
        actions.setAlignment(Pos.CENTER_LEFT);

        writtenArea.getChildren().setAll(statsRow, editor, actions, submissionStatus);
        VBox.setVgrow(writtenArea, Priority.ALWAYS);
    }

    private static void setStatusStyle(Label label, String text, String styleClass) {
        label.setText(text);
        label.getStyleClass().removeAll("status-text-ok", "status-text-warn", "status-text-bad", "status-text-info", "status-text-muted");
        label.getStyleClass().add(styleClass);
    }

    private void updateStats(String text) {
        if (text == null || text.isBlank()) {
            wordCountLabel.setText("Words: 0  \u00b7  Characters: 0");
            return;
        }
        int chars = text.length();
        String trimmed = text.trim();
        String[] words = trimmed.split("\\s+");
        int count = trimmed.isEmpty() ? 0 : words.length;
        wordCountLabel.setText("Words: " + count + "  \u00b7  Characters: " + chars);
    }

    private void insertQuestionHeader() {
        String current = editor.getText();
        int questionNumber = 1;
        if (current != null) {
            String[] lines = current.split("\n");
            for (String line : lines) {
                if (line.trim().toLowerCase().startsWith("--- question")) {
                    questionNumber++;
                }
            }
        }
        String header = (current != null && !current.isEmpty() && !current.endsWith("\n\n") ? "\n\n" : "")
                + "--- Question " + questionNumber + " ---\n";
        editor.appendText(header);
        editor.requestFocus();
        editor.positionCaret(editor.getText().length());
    }

    private void confirmClear() {
        if (Ui.confirmDestructive(this, "Clear Answer Sheet?",
                "This will remove all text from your current answer sheet.",
                "Clear text")) {
            editor.clear();
            saveDraftNow(true);
        }
    }

    private void loadInitialContent() {
        Thread worker = new Thread(() -> {
            String draft = SubmissionService.loadLocalDraft(room.roomCode(), studentName);
            Platform.runLater(() -> {
                if (draft != null && !draft.isBlank()) {
                    editor.setText(draft);
                    updateStats(draft);
                    isDirty = false;
                    setStatusStyle(autoSaveLabel, "Restored local draft", "status-text-ok");
                }
            });
        }, "load-exam-draft");
        worker.setDaemon(true);
        worker.start();
    }

    private void startAutoSaveScheduler() {
        autoSaveScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "exam-editor-autosave");
            t.setDaemon(true);
            return t;
        });
        autoSaveScheduler.scheduleWithFixedDelay(() -> {
            if (isDirty) {
                saveDraftNow(false);
            }
        }, 5, 5, TimeUnit.SECONDS);
    }

    public void saveDraftNow(boolean userFeedback) {
        String content = editor.getText();
        Thread worker = new Thread(() -> {
            try {
                SubmissionService.saveLocalDraft(room.roomCode(), studentName, rollNumber, content);
                isDirty = false;
                long now = System.currentTimeMillis();
                Platform.runLater(() -> {
                    setStatusStyle(autoSaveLabel, "Saved locally (" + TIME_FMT.format(Instant.ofEpochMilli(now)) + ")", "status-text-ok");
                    if (userFeedback) {
                        Ui.toast(this, "Draft saved locally to your secure exam folder.", true);
                    }
                });
            } catch (IOException ex) {
                Platform.runLater(() -> setStatusStyle(autoSaveLabel, "Save error", "status-text-bad"));
            }
        }, "save-draft");
        worker.setDaemon(true);
        worker.start();
    }

    private void confirmSubmit() {
        String content = editor.getText();
        if (content == null || content.strip().isEmpty()) {
            Ui.toast(this, "Cannot submit an empty answer sheet.", false);
            Motion.shake(editor);
            return;
        }

        if (Ui.confirmAction(this, Icons.SEND, "Submit Exam Answer?",
                "Your answers will be packaged as a formatted Word document (.docx) and uploaded to your teacher. You can edit and re-submit before the exam ends.",
                "Submit Answer")) {
            submitBtn.setDisable(true);
            submissionStatus.setVisible(true);
            submissionStatus.setManaged(true);
            setStatusStyle(submissionStatus, "Submitting answer to teacher\u2026", "status-text-info");

            Thread worker = new Thread(() -> {
                try {
                    SubmissionService.submitTextAnswer(room.id(), studentName, rollNumber, content, room.roomCode());
                    isDirty = false;
                    long now = System.currentTimeMillis();
                    Platform.runLater(() -> {
                        submitBtn.setDisable(false);
                        setStatusStyle(autoSaveLabel, "Saved & Submitted (" + TIME_FMT.format(Instant.ofEpochMilli(now)) + ")", "status-text-ok");
                        setStatusStyle(submissionStatus,
                                "Submitted at " + TIME_FMT.format(Instant.ofEpochMilli(now))
                                        + " \u00b7 Your teacher can now view your submission (you may re-submit updates anytime).",
                                "status-text-ok");
                        Ui.toast(this, "Exam answer submitted successfully to your teacher!", true);
                    });
                } catch (IOException | SQLException ex) {
                    Platform.runLater(() -> {
                        submitBtn.setDisable(false);
                        setStatusStyle(submissionStatus, "Submission failed: " + ex.getMessage(), "status-text-bad");
                        Ui.toast(this, "Submission failed: " + ex.getMessage(), false);
                    });
                }
            }, "submit-exam");
            worker.setDaemon(true);
            worker.start();
        }
    }

    public void stop() {
        codeIdePane.stop();
        if (autoSaveScheduler != null) {
            if (isDirty) {
                try {
                    SubmissionService.saveLocalDraft(room.roomCode(), studentName, rollNumber, editor.getText());
                } catch (Exception ignored) {
                }
            }
            autoSaveScheduler.shutdownNow();
            autoSaveScheduler = null;
        }
    }
}
