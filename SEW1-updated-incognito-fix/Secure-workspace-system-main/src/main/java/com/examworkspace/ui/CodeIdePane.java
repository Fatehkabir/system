package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.ide.CodeCompletionEngine;
import com.examworkspace.ide.CodeLanguage;
import com.examworkspace.ide.CodeRunner;
import com.examworkspace.ide.SyntaxHighlighter;
import com.examworkspace.model.Room;
import com.examworkspace.submission.SubmissionService;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.stage.Window;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/**
 * Built-in multi-language Code IDE for Keystone's student exam workspace.
 * Powered by RichTextFX with VS Code-style syntax highlighting, offline smart autocomplete,
 * auto-closing brackets/quotes, matching-bracket highlights, custom stdin input,
 * timeout-guarded hidden execution, and native source-file submission.
 */
final class CodeIdePane extends VBox {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Room room;
    private final String studentName;
    private final String rollNumber;

    private final Map<CodeLanguage, String> buffers = new EnumMap<>(CodeLanguage.class);
    private CodeLanguage activeLanguage = CodeLanguage.JAVA;
    private boolean switchingLanguage = false;
    private boolean suppressAutocomplete = false;
    private volatile boolean isDirty = false;
    private volatile CodeRunner.RunHandle activeRun;
    private ScheduledExecutorService autoSaveScheduler;

    private final ComboBox<CodeLanguage> languageBox =
            new ComboBox<>(FXCollections.observableArrayList(CodeLanguage.values()));
    private final Label toolchainChip = new Label("Checking\u2026");
    private final Button runBtn = Ui.primaryButton("Run Code", Icons.PLAY);
    private final Button stopBtn = new Button("Stop", Icons.of(Icons.STOP, 12));
    private final Button resetBtn = new Button("Template", Icons.of(Icons.REFRESH, 13));
    private final Button saveBtn = new Button("Save Draft", Icons.of(Icons.SAVE, 13));
    private final Button submitBtn = new Button("Submit Code", Icons.of(Icons.SEND, 13, "icon-on-accent"));

    private final CodeArea codeArea = new CodeArea();
    private final TextArea stdinArea = new TextArea();
    private final TextArea consoleArea = new TextArea();

    private final Popup autocompletePopup = new Popup();
    private final VBox autocompleteBox = new VBox();
    private final ListView<CodeCompletionEngine.Suggestion> autocompleteList = new ListView<>();
    private CodeCompletionEngine.CompletionContext activeCompletion;

    private final Label consoleStatusChip = new Label("Idle");
    private final Label autoSaveLabel = new Label("Draft ready");
    private final Label cursorLabel = new Label("Ln 1, Col 1");
    private final Label submitStatusLabel = new Label();

    CodeIdePane(Room room, String studentName, String rollNumber) {
        this.room = room;
        this.studentName = studentName;
        this.rollNumber = rollNumber == null ? "" : rollNumber;

        setSpacing(10);
        VBox.setVgrow(this, Priority.ALWAYS);

        buildToolbar();
        buildAutocompletePopup();
        buildWorkspaceSplit();
        buildFooter();

        loadLanguageBuffer(activeLanguage);
        updateToolchainBadge(activeLanguage);
        startAutoSave();
    }

    private void buildToolbar() {
        languageBox.setValue(activeLanguage);
        languageBox.setPrefWidth(165);
        languageBox.setOnAction(e -> {
            CodeLanguage chosen = languageBox.getValue();
            if (chosen != null && chosen != activeLanguage) {
                hideAutocomplete();
                buffers.put(activeLanguage, codeArea.getText());
                saveDraftNow(activeLanguage, codeArea.getText(), false);
                activeLanguage = chosen;
                loadLanguageBuffer(chosen);
                updateToolchainBadge(chosen);
            }
        });

        toolchainChip.getStyleClass().add("chip");

        resetBtn.getStyleClass().addAll("quiet", "sm");
        resetBtn.setTooltip(new Tooltip("Restore starter template for this language"));
        Motion.press(resetBtn);
        resetBtn.setOnAction(e -> {
            if (Ui.confirmAction(this, Icons.REFRESH, "Reset to Starter Template?",
                    "Replace the current " + activeLanguage.displayName() + " code with the starter template?",
                    "Reset code")) {
                hideAutocomplete();
                suppressAutocomplete = true;
                try {
                    codeArea.replaceText(activeLanguage.starterCode());
                } finally {
                    suppressAutocomplete = false;
                }
                buffers.put(activeLanguage, codeArea.getText());
                isDirty = true;
                applySyntaxHighlighting();
            }
        });

        runBtn.getStyleClass().add("sm");
        runBtn.setTooltip(new Tooltip("Compile & run code (Ctrl+Enter)"));
        runBtn.setOnAction(e -> runCurrentCode());

        stopBtn.getStyleClass().addAll("danger", "sm");
        stopBtn.setDisable(true);
        stopBtn.setTooltip(new Tooltip("Terminate running program"));
        Motion.press(stopBtn);
        stopBtn.setOnAction(e -> stopCurrentRun());

        saveBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(saveBtn);
        saveBtn.setOnAction(e -> saveDraftNow(activeLanguage, codeArea.getText(), true));

        submitBtn.getStyleClass().addAll("success-solid", "sm");
        Motion.press(submitBtn);
        submitBtn.setOnAction(e -> confirmSubmitCode());

        HBox toolbar = new HBox(8, languageBox, toolchainChip, resetBtn, Ui.spacer(), runBtn, stopBtn, saveBtn, submitBtn);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        getChildren().add(toolbar);
    }

    private void buildAutocompletePopup() {
        autocompleteList.getStyleClass().add("ide-ac-list");
        autocompleteList.setFocusTraversable(false);
        autocompleteList.setPrefWidth(320);
        autocompleteList.setFixedCellSize(28);
        autocompleteList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(CodeCompletionEngine.Suggestion item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                Label badge = new Label(item.kind().badge());
                badge.getStyleClass().addAll("ide-ac-badge", "ide-ac-badge-" + item.kind().name().toLowerCase());

                Label name = new Label(item.label());
                name.getStyleClass().add("ide-ac-label");

                Label detail = new Label(item.detail() == null ? "" : item.detail());
                detail.getStyleClass().add("ide-ac-detail");

                HBox row = new HBox(8, badge, name, Ui.spacer(), detail);
                row.setAlignment(Pos.CENTER_LEFT);
                setGraphic(row);
                setText(null);
            }
        });

        autocompleteList.setOnMouseClicked(e -> {
            if (e.getClickCount() >= 1) {
                acceptSelectedSuggestion();
            }
        });

        autocompleteBox.getStyleClass().add("ide-autocomplete-popup");
        autocompleteBox.getChildren().add(autocompleteList);
        var cssUrl = ExamWorkspaceApp.class.getResource("app.css");
        if (cssUrl != null) {
            autocompleteBox.getStylesheets().add(cssUrl.toExternalForm());
        }

        autocompletePopup.setAutoHide(true);
        autocompletePopup.setHideOnEscape(true);
        autocompletePopup.getContent().add(autocompleteBox);
    }

    private void buildWorkspaceSplit() {
        codeArea.setParagraphGraphicFactory(LineNumberFactory.get(codeArea));
        codeArea.setWrapText(false);
        codeArea.getStyleClass().add("ide-code-area");

        codeArea.textProperty().addListener((obs, oldText, newText) -> {
            applySyntaxHighlighting();
            if (!switchingLanguage) {
                buffers.put(activeLanguage, newText);
                isDirty = true;
                setStatusStyle(autoSaveLabel, "Unsaved changes", "status-text-warn");
                if (!suppressAutocomplete) {
                    Platform.runLater(() -> triggerAutocomplete(false));
                }
            }
        });

        codeArea.caretPositionProperty().addListener((obs, oldPos, newPos) -> {
            updateCursorIndicator(newPos.intValue());
            applySyntaxHighlighting();
        });

        codeArea.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (!isFocused) {
                hideAutocomplete();
            }
        });

        installEditorKeyHandlers();

        VirtualizedScrollPane<CodeArea> editorScroll = new VirtualizedScrollPane<>(codeArea);
        editorScroll.getStyleClass().add("ide-editor-scroll");
        StackPane editorFrame = new StackPane(editorScroll);
        editorFrame.getStyleClass().add("ide-editor-frame");

        // Bottom I/O: Custom Input (stdin) + Output Console
        Label stdinTitle = new Label("CUSTOM INPUT (STDIN)");
        stdinTitle.getStyleClass().add("section-heading");
        HBox stdinHeader = new HBox(stdinTitle);
        stdinHeader.setAlignment(Pos.CENTER_LEFT);
        stdinHeader.getStyleClass().add("ide-io-header");

        stdinArea.setPromptText("Optional program input (for Scanner, input(), cin, scanf)...");
        stdinArea.setWrapText(true);
        stdinArea.getStyleClass().add("ide-console");
        VBox.setVgrow(stdinArea, Priority.ALWAYS);

        VBox stdinPane = new VBox(stdinHeader, stdinArea);
        stdinPane.getStyleClass().add("ide-io-panel");

        Label outTitle = new Label("OUTPUT CONSOLE");
        outTitle.getStyleClass().add("section-heading");
        consoleStatusChip.getStyleClass().add("chip");

        Button clearConsoleBtn = new Button("Clear");
        clearConsoleBtn.getStyleClass().addAll("ghost", "sm");
        clearConsoleBtn.setOnAction(e -> {
            consoleArea.clear();
            setConsoleBadge("Idle", null);
        });

        HBox outHeader = new HBox(8, outTitle, consoleStatusChip, Ui.spacer(), clearConsoleBtn);
        outHeader.setAlignment(Pos.CENTER_LEFT);
        outHeader.getStyleClass().add("ide-io-header");

        consoleArea.setEditable(false);
        consoleArea.setWrapText(true);
        consoleArea.setPromptText("Program output and compiler diagnostics will appear here...");
        consoleArea.getStyleClass().add("ide-console");
        VBox.setVgrow(consoleArea, Priority.ALWAYS);

        VBox consolePane = new VBox(outHeader, consoleArea);
        consolePane.getStyleClass().add("ide-io-panel");

        SplitPane ioSplit = new SplitPane(stdinPane, consolePane);
        ioSplit.setOrientation(Orientation.HORIZONTAL);
        ioSplit.setDividerPositions(0.32);
        ioSplit.getStyleClass().add("ide-split-pane");

        SplitPane mainSplit = new SplitPane(editorFrame, ioSplit);
        mainSplit.setOrientation(Orientation.VERTICAL);
        mainSplit.setDividerPositions(0.64);
        mainSplit.getStyleClass().add("ide-split-pane");
        VBox.setVgrow(mainSplit, Priority.ALWAYS);

        getChildren().add(mainSplit);
    }

    private void installEditorKeyHandlers() {
        codeArea.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            // Autocomplete navigation when popup is visible
            if (autocompletePopup.isShowing()) {
                if (event.getCode() == KeyCode.DOWN) {
                    event.consume();
                    moveAutocompleteSelection(1);
                    return;
                }
                if (event.getCode() == KeyCode.UP) {
                    event.consume();
                    moveAutocompleteSelection(-1);
                    return;
                }
                if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.TAB) {
                    event.consume();
                    acceptSelectedSuggestion();
                    return;
                }
                if (event.getCode() == KeyCode.ESCAPE) {
                    event.consume();
                    hideAutocomplete();
                    return;
                }
                if (event.getCode() == KeyCode.LEFT || event.getCode() == KeyCode.RIGHT
                        || event.getCode() == KeyCode.HOME || event.getCode() == KeyCode.END) {
                    hideAutocomplete();
                }
            }

            // Ctrl+Space -> invoke autocomplete manually
            if (event.getCode() == KeyCode.SPACE && event.isControlDown()) {
                event.consume();
                triggerAutocomplete(true);
                return;
            }

            // Ctrl+Enter -> Compile & Run
            if (event.getCode() == KeyCode.ENTER && event.isControlDown()) {
                event.consume();
                hideAutocomplete();
                if (!runBtn.isDisable()) {
                    runCurrentCode();
                }
                return;
            }

            // Tab -> 4 spaces
            if (event.getCode() == KeyCode.TAB && !event.isControlDown() && !event.isAltDown()) {
                event.consume();
                codeArea.replaceSelection("    ");
                return;
            }

            // Paired backspace: delete both chars in (), [], {}, "", ''
            if (event.getCode() == KeyCode.BACK_SPACE && codeArea.getSelection().getLength() == 0) {
                int caret = codeArea.getCaretPosition();
                String text = codeArea.getText();
                if (caret > 0 && caret < text.length()
                        && isAutoClosePair(text.charAt(caret - 1), text.charAt(caret))) {
                    event.consume();
                    suppressAutocomplete = true;
                    try {
                        codeArea.replaceText(caret - 1, caret + 1, "");
                    } finally {
                        suppressAutocomplete = false;
                    }
                    hideAutocomplete();
                    return;
                }
            }

            // Smart Enter: auto-indent & expand {|} blocks cleanly
            if (event.getCode() == KeyCode.ENTER && !event.isShiftDown() && !event.isAltDown()) {
                int caret = codeArea.getCaretPosition();
                String text = codeArea.getText();
                int lineStart = text.lastIndexOf('\n', Math.max(0, caret - 1)) + 1;
                String currentLine = text.substring(lineStart, caret);
                StringBuilder indent = new StringBuilder();
                for (int i = 0; i < currentLine.length(); i++) {
                    char ch = currentLine.charAt(i);
                    if (ch == ' ' || ch == '\t') {
                        indent.append(ch);
                    } else {
                        break;
                    }
                }
                boolean betweenBraces = caret > 0 && caret < text.length()
                        && text.charAt(caret - 1) == '{' && text.charAt(caret) == '}';
                if (betweenBraces) {
                    event.consume();
                    String inner = "\n" + indent + "    \n" + indent;
                    suppressAutocomplete = true;
                    try {
                        codeArea.replaceSelection(inner);
                        codeArea.moveTo(caret + 1 + indent.length() + 4);
                    } finally {
                        suppressAutocomplete = false;
                    }
                    return;
                }
                String trimmed = currentLine.stripTrailing();
                if (trimmed.endsWith("{") || trimmed.endsWith(":")) {
                    indent.append("    ");
                }
                if (!indent.isEmpty()) {
                    event.consume();
                    suppressAutocomplete = true;
                    try {
                        codeArea.replaceSelection("\n" + indent);
                    } finally {
                        suppressAutocomplete = false;
                    }
                }
            }
        });

        // Auto-closing brackets & quotes + skip-over closing character
        codeArea.addEventFilter(KeyEvent.KEY_TYPED, event -> {
            if (event.isControlDown() || event.isAltDown() || event.isMetaDown()) {
                return;
            }
            String ch = event.getCharacter();
            if (ch == null || ch.length() != 1) {
                return;
            }
            char c = ch.charAt(0);
            int caret = codeArea.getCaretPosition();
            String text = codeArea.getText();

            // Skip over already-present closing char
            if ((c == ')' || c == ']' || c == '}' || c == '"' || c == '\'')
                    && codeArea.getSelection().getLength() == 0
                    && caret < text.length() && text.charAt(caret) == c) {
                event.consume();
                codeArea.moveTo(caret + 1);
                return;
            }

            char closing = autoCloseFor(c);
            if (closing != 0) {
                // Only auto-close quotes if next char is whitespace, closing delimiter, or end of line
                if ((c == '"' || c == '\'') && caret < text.length()) {
                    char next = text.charAt(caret);
                    if (Character.isLetterOrDigit(next) || next == '_') {
                        return;
                    }
                }
                event.consume();
                String selected = codeArea.getSelectedText();
                suppressAutocomplete = true;
                try {
                    if (selected != null && !selected.isEmpty()) {
                        int start = codeArea.getSelection().getStart();
                        codeArea.replaceSelection(c + selected + closing);
                        codeArea.selectRange(start + 1, start + 1 + selected.length());
                    } else {
                        codeArea.replaceSelection(String.valueOf(c) + closing);
                        codeArea.moveTo(caret + 1);
                    }
                } finally {
                    suppressAutocomplete = false;
                }
            }
        });
    }

    private void triggerAutocomplete(boolean manualInvoke) {
        if (!codeArea.isFocused() || getScene() == null || getScene().getWindow() == null) {
            hideAutocomplete();
            return;
        }
        String text = codeArea.getText();
        int caret = codeArea.getCaretPosition();
        CodeCompletionEngine.CompletionContext ctx = CodeCompletionEngine.complete(activeLanguage, text, caret);

        boolean shouldShow = !ctx.suggestions().isEmpty()
                && (manualInvoke || ctx.memberTriggered() || ctx.prefix().length() >= 2);
        if (!shouldShow) {
            hideAutocomplete();
            return;
        }

        activeCompletion = ctx;
        autocompleteList.getItems().setAll(ctx.suggestions());
        autocompleteList.getSelectionModel().selectFirst();
        int visibleRows = Math.min(ctx.suggestions().size(), 8);
        autocompleteList.setPrefHeight(visibleRows * 28 + 6);

        // Sync light/dark theme with main scene
        boolean light = getScene().getRoot().getStyleClass().contains("theme-light");
        autocompleteBox.getStyleClass().remove("theme-light");
        if (light) {
            autocompleteBox.getStyleClass().add("theme-light");
        }

        Optional<Bounds> caretBounds = codeArea.getCaretBounds();
        Window owner = getScene().getWindow();
        if (caretBounds.isPresent()) {
            Bounds b = caretBounds.get();
            double x = b.getMinX();
            double y = b.getMaxY() + 4;
            if (!autocompletePopup.isShowing()) {
                autocompletePopup.show(owner, x, y);
            } else {
                autocompletePopup.setX(x);
                autocompletePopup.setY(y);
            }
        }
    }

    private void moveAutocompleteSelection(int delta) {
        int count = autocompleteList.getItems().size();
        if (count == 0) {
            return;
        }
        int cur = autocompleteList.getSelectionModel().getSelectedIndex();
        int next = (cur + delta + count) % count;
        autocompleteList.getSelectionModel().select(next);
        autocompleteList.scrollTo(next);
    }

    private void acceptSelectedSuggestion() {
        CodeCompletionEngine.Suggestion chosen = autocompleteList.getSelectionModel().getSelectedItem();
        CodeCompletionEngine.CompletionContext ctx = activeCompletion;
        hideAutocomplete();
        if (chosen == null || ctx == null) {
            return;
        }
        String text = codeArea.getText();
        int start = Math.max(0, Math.min(ctx.replaceStart(), text.length()));
        int end = Math.max(start, Math.min(ctx.replaceEnd(), text.length()));

        // Preserve current line indentation for multi-line snippets
        String insert = chosen.insertText();
        if (insert.contains("\n")) {
            int lineStart = text.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
            StringBuilder indent = new StringBuilder();
            for (int i = lineStart; i < start; i++) {
                char c = text.charAt(i);
                if (c == ' ' || c == '\t') {
                    indent.append(c);
                } else {
                    break;
                }
            }
            if (!indent.isEmpty()) {
                insert = insert.replace("\n", "\n" + indent);
            }
        }

        suppressAutocomplete = true;
        try {
            codeArea.replaceText(start, end, insert);
            int targetCaret = Math.max(start, start + insert.length() - chosen.caretOffsetBack());
            codeArea.moveTo(targetCaret);
        } finally {
            suppressAutocomplete = false;
        }
        codeArea.requestFocus();
    }

    private void hideAutocomplete() {
        if (autocompletePopup.isShowing()) {
            autocompletePopup.hide();
        }
        activeCompletion = null;
    }

    private void applySyntaxHighlighting() {
        String text = codeArea.getText();
        if (text == null || text.isEmpty()) {
            return;
        }
        List<SyntaxHighlighter.TokenSpan> tokens = SyntaxHighlighter.tokenize(activeLanguage, text);
        Optional<SyntaxHighlighter.BracketMatch> match =
                SyntaxHighlighter.findMatchingBracket(activeLanguage, text, codeArea.getCaretPosition());

        int matchOpen = match.map(SyntaxHighlighter.BracketMatch::openIndex).orElse(-1);
        int matchClose = match.map(SyntaxHighlighter.BracketMatch::closeIndex).orElse(-1);

        StyleSpansBuilder<Collection<String>> builder = new StyleSpansBuilder<>();
        int lastEnd = 0;
        for (SyntaxHighlighter.TokenSpan span : tokens) {
            if (span.start() > lastEnd) {
                builder.add(Collections.emptyList(), span.start() - lastEnd);
            }
            int spanLen = span.end() - span.start();
            if (spanLen == 1 && (span.start() == matchOpen || span.start() == matchClose)) {
                builder.add(List.of(span.styleClass(), "syntax-bracket-match"), 1);
            } else {
                builder.add(Collections.singleton(span.styleClass()), spanLen);
            }
            lastEnd = span.end();
        }
        if (lastEnd < text.length()) {
            builder.add(Collections.emptyList(), text.length() - lastEnd);
        }
        StyleSpans<Collection<String>> spans = builder.create();
        codeArea.setStyleSpans(0, spans);
    }

    private void buildFooter() {
        autoSaveLabel.getStyleClass().add("status-text-muted");
        cursorLabel.getStyleClass().add("table-cell-mono");
        submitStatusLabel.setWrapText(true);
        submitStatusLabel.setVisible(false);
        submitStatusLabel.setManaged(false);

        Label shortcutHint = new Label("Ctrl+Space Suggestions  \u00b7  Ctrl+Enter Run  \u00b7  Tab 4 spaces");
        shortcutHint.getStyleClass().add("cell-subtitle");

        HBox footer = new HBox(12, autoSaveLabel, shortcutHint, Ui.spacer(), cursorLabel);
        footer.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(footer, submitStatusLabel);
    }

    private void loadLanguageBuffer(CodeLanguage lang) {
        switchingLanguage = true;
        suppressAutocomplete = true;
        try {
            String text = buffers.get(lang);
            if (text == null) {
                String diskDraft = SubmissionService.loadLocalCodeDraft(room.roomCode(), studentName, lang);
                text = (diskDraft != null && !diskDraft.isBlank()) ? diskDraft : lang.starterCode();
                buffers.put(lang, text);
            }
            codeArea.replaceText(text);
            codeArea.moveTo(0);
            codeArea.requestFollowCaret();
            applySyntaxHighlighting();
            updateCursorIndicator(0);
        } finally {
            suppressAutocomplete = false;
            switchingLanguage = false;
        }
    }

    private void updateToolchainBadge(CodeLanguage lang) {
        toolchainChip.setText("Checking\u2026");
        toolchainChip.getStyleClass().setAll("chip");
        Ui.runAsync(() -> CodeRunner.detect(lang), tc -> {
            if (activeLanguage != lang) {
                return;
            }
            toolchainChip.setText(tc.summary());
            toolchainChip.getStyleClass().setAll("chip", tc.available() ? "chip-success" : "chip-warn");
        }, err -> {
            toolchainChip.setText("Unavailable");
            toolchainChip.getStyleClass().setAll("chip", "chip-warn");
        });
    }

    private void runCurrentCode() {
        String source = codeArea.getText();
        if (source == null || source.isBlank()) {
            Ui.toast(this, "Write some code before running.", false);
            Motion.shake(codeArea);
            return;
        }
        CodeLanguage lang = activeLanguage;
        String input = stdinArea.getText();
        Path workDir = SubmissionService.getWorkDirPath(room.roomCode(), studentName);

        runBtn.setDisable(true);
        stopBtn.setDisable(false);
        setConsoleBadge("Running\u2026", "chip-accent");
        consoleArea.setText("Compiling and executing " + lang.displayName() + "\u2026\n");

        CodeRunner.RunHandle handle = new CodeRunner.RunHandle();
        activeRun = handle;

        Thread worker = new Thread(() -> {
            CodeRunner.RunResult result = CodeRunner.run(lang, source, input, workDir,
                    CodeRunner.DEFAULT_RUN_TIMEOUT_SEC, handle);
            Platform.runLater(() -> {
                if (activeRun == handle) {
                    activeRun = null;
                }
                runBtn.setDisable(false);
                stopBtn.setDisable(true);
                renderRunResult(result);
            });
        }, "keystone-code-runner");
        worker.setDaemon(true);
        worker.start();
    }

    private void stopCurrentRun() {
        CodeRunner.RunHandle handle = activeRun;
        if (handle != null) {
            handle.cancel();
            stopBtn.setDisable(true);
            setConsoleBadge("Stopping\u2026", "chip-warn");
        }
    }

    private void renderRunResult(CodeRunner.RunResult r) {
        StringBuilder out = new StringBuilder();
        if (r.stdout() != null && !r.stdout().isEmpty()) {
            out.append(r.stdout());
            if (!r.stdout().endsWith("\n")) {
                out.append("\n");
            }
        }
        if (r.stderr() != null && !r.stderr().isEmpty()) {
            if (!out.isEmpty()) {
                out.append("\n");
            }
            out.append("--- Diagnostics / Stderr ---\n").append(r.stderr());
            if (!r.stderr().endsWith("\n")) {
                out.append("\n");
            }
        }
        if (r.errorMessage() != null && !r.errorMessage().isBlank()) {
            if (!out.isEmpty()) {
                out.append("\n");
            }
            out.append("[ ").append(r.errorMessage()).append(" ]\n");
        }
        if (out.isEmpty()) {
            out.append("(Program finished with no output)\n");
        }
        consoleArea.setText(out.toString());

        if (r.cancelled()) {
            setConsoleBadge("Stopped", "chip-warn");
        } else if (r.timedOut()) {
            setConsoleBadge("Timed Out (" + CodeRunner.DEFAULT_RUN_TIMEOUT_SEC + "s)", "chip-danger");
        } else if (!r.compiled()) {
            setConsoleBadge("Compile Error", "chip-danger");
        } else if (r.exitCode() == 0) {
            setConsoleBadge("Exit 0  \u00b7  " + r.durationMs() + " ms", "chip-success");
        } else {
            setConsoleBadge("Exit " + r.exitCode() + "  \u00b7  " + r.durationMs() + " ms", "chip-danger");
        }
    }

    private void setConsoleBadge(String text, String variantClass) {
        consoleStatusChip.setText(text);
        consoleStatusChip.getStyleClass().setAll("chip");
        if (variantClass != null) {
            consoleStatusChip.getStyleClass().add(variantClass);
        }
    }

    private void confirmSubmitCode() {
        String code = codeArea.getText();
        if (code == null || code.strip().isEmpty()) {
            Ui.toast(this, "Cannot submit empty source code.", false);
            Motion.shake(codeArea);
            return;
        }
        CodeLanguage lang = activeLanguage;
        String exportName = SubmissionService.getSubmissionExportFileName(studentName, rollNumber, lang.defaultFileName());
        if (!Ui.confirmAction(this, Icons.SEND, "Submit " + lang.displayName() + " Code?",
                "Your source code will be uploaded to your teacher as \"" + exportName
                        + "\". You can edit and re-submit before the exam ends.",
                "Submit Code")) {
            return;
        }

        submitBtn.setDisable(true);
        submitStatusLabel.setVisible(true);
        submitStatusLabel.setManaged(true);
        setStatusStyle(submitStatusLabel, "Submitting " + exportName + " to teacher\u2026", "status-text-info");

        Thread worker = new Thread(() -> {
            try {
                SubmissionService.submitCodeAnswer(room.id(), studentName, rollNumber, lang, code, room.roomCode());
                isDirty = false;
                long now = System.currentTimeMillis();
                Platform.runLater(() -> {
                    submitBtn.setDisable(false);
                    setStatusStyle(autoSaveLabel, "Saved & Submitted (" + TIME_FMT.format(Instant.ofEpochMilli(now)) + ")", "status-text-ok");
                    setStatusStyle(submitStatusLabel,
                            "Submitted " + exportName + " at " + TIME_FMT.format(Instant.ofEpochMilli(now))
                                    + " \u00b7 Your teacher can preview and download your runnable code.",
                            "status-text-ok");
                    Ui.toast(this, "Code submitted as " + exportName + "!", true);
                });
            } catch (IOException | SQLException ex) {
                Platform.runLater(() -> {
                    submitBtn.setDisable(false);
                    setStatusStyle(submitStatusLabel, "Submission failed: " + ex.getMessage(), "status-text-bad");
                    Ui.toast(this, "Submission failed: " + ex.getMessage(), false);
                });
            }
        }, "submit-code-answer");
        worker.setDaemon(true);
        worker.start();
    }

    private void startAutoSave() {
        autoSaveScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ide-autosave");
            t.setDaemon(true);
            return t;
        });
        autoSaveScheduler.scheduleWithFixedDelay(() -> {
            if (isDirty) {
                CodeLanguage lang = activeLanguage;
                String snap = buffers.getOrDefault(lang, "");
                saveDraftNow(lang, snap, false);
            }
        }, 5, 5, TimeUnit.SECONDS);
    }

    private void saveDraftNow(CodeLanguage lang, String content, boolean userFeedback) {
        Thread worker = new Thread(() -> {
            try {
                SubmissionService.saveLocalCodeDraft(room.roomCode(), studentName, lang, content);
                isDirty = false;
                long now = System.currentTimeMillis();
                Platform.runLater(() -> {
                    setStatusStyle(autoSaveLabel, "Saved locally (" + TIME_FMT.format(Instant.ofEpochMilli(now)) + ")", "status-text-ok");
                    if (userFeedback) {
                        Ui.toast(this, lang.displayName() + " draft saved locally.", true);
                    }
                });
            } catch (IOException ex) {
                Platform.runLater(() -> setStatusStyle(autoSaveLabel, "Save error", "status-text-bad"));
            }
        }, "ide-save-draft");
        worker.setDaemon(true);
        worker.start();
    }

    private void updateCursorIndicator(int caretPos) {
        String text = codeArea.getText();
        if (text == null) {
            cursorLabel.setText("Ln 1, Col 1");
            return;
        }
        int clamped = Math.max(0, Math.min(caretPos, text.length()));
        int line = 1;
        int lastNewline = -1;
        for (int i = 0; i < clamped; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lastNewline = i;
            }
        }
        int col = clamped - lastNewline;
        cursorLabel.setText("Ln " + line + ", Col " + col);
    }

    private static char autoCloseFor(char c) {
        return switch (c) {
            case '(' -> ')';
            case '[' -> ']';
            case '{' -> '}';
            case '"' -> '"';
            case '\'' -> '\'';
            default -> 0;
        };
    }

    private static boolean isAutoClosePair(char open, char close) {
        return autoCloseFor(open) == close && close != 0;
    }

    private static void setStatusStyle(Label label, String text, String styleClass) {
        label.setText(text);
        label.getStyleClass().removeAll("status-text-ok", "status-text-warn", "status-text-bad", "status-text-info", "status-text-muted");
        label.getStyleClass().add(styleClass);
    }

    void stop() {
        hideAutocomplete();
        stopCurrentRun();
        if (autoSaveScheduler != null) {
            if (isDirty) {
                try {
                    SubmissionService.saveLocalCodeDraft(room.roomCode(), studentName, activeLanguage, codeArea.getText());
                } catch (Exception ignored) {
                }
            }
            autoSaveScheduler.shutdownNow();
            autoSaveScheduler = null;
        }
    }
}
