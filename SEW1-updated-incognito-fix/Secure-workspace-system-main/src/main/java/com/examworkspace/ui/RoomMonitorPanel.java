package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import com.examworkspace.alerts.RoomLookup;
import com.examworkspace.browser.UrlAllowlistPolicy;
import com.examworkspace.model.Room;
import com.examworkspace.model.RoomMember;
import com.examworkspace.monitor.AllowedApp;
import com.examworkspace.monitor.LockStore;
import com.examworkspace.monitor.ViolationStore;
import com.examworkspace.room.RoomService;
import com.examworkspace.room.RoomUrlPolicyService;
import com.examworkspace.submission.SubmissionService;
import java.awt.Toolkit;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.ObservableMap;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

/**
 * Live Monitor panel inside a room workspace: displays realtime KPIs, active student locks,
 * violation history & evidence screenshots, and exposes the dedicated Roster & Submissions pane
 * for the RoomView workspace tabs.
 */
public class RoomMonitorPanel extends VBox {

    private static final long POLL_SECONDS = 2;
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final DateTimeFormatter TIME_TODAY = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZONE);
    private static final DateTimeFormatter TIME_OTHER_DAY = DateTimeFormatter.ofPattern("dd MMM HH:mm:ss").withZone(ZONE);

    private final Room room;
    private final ObservableList<AlertRow> allRows = FXCollections.observableArrayList();
    private final FilteredList<AlertRow> filteredRows = new FilteredList<>(allRows, r -> true);
    private final ObservableMap<String, LockStore.LockedStudent> activeLocks = FXCollections.observableHashMap();

    private final IntegerProperty lockedCount = new SimpleIntegerProperty(0);
    private final IntegerProperty violationCount = new SimpleIntegerProperty(0);
    private final IntegerProperty activeStudentCount = new SimpleIntegerProperty(0);
    private final IntegerProperty submissionCount = new SimpleIntegerProperty(0);

    private final Label allowedLabel = new Label();
    private final Label bannerLabel = new Label("No violations recorded yet \u2014 monitoring active.");
    private final HBox bannerBox = new HBox(9);

    private final Label statViolations = new Label("0");
    private final Label statLocked = new Label("0");
    private final Label statWebsites = new Label("Open");
    private final Label statActiveStudents = new Label("0");
    private final Label statInactiveStudents = new Label("0");

    private final VBox rosterSection = new VBox(10);
    private final Label rosterHeading = new Label("Student Roster & Live Activity");

    private final VBox submissionsSection = new VBox(10);
    private final Label submissionsHeading = new Label("Exam Submissions");
    private final ScrollPane rosterAndSubmissionsPane;

    private final TextField searchField = Ui.searchField("Filter violations by student, app, or website...");
    private final TableView<AlertRow> table = new TableView<>(filteredRows);

    private ScheduledExecutorService poller;
    private long lastSeenId = 0;
    private boolean historyLoaded = false;
    private Consumer<String> notifier = message -> { };

    private final ObservableList<String> lockedNames = FXCollections.observableArrayList();
    private List<SubmissionService.SubmissionRecord> lastSubmissions = null;
    private final VBox lockedSection = new VBox(8);
    private final Label lockedHeading = new Label();

    public static class AlertRow {
        private final String studentLabel;
        private final String studentRawName;
        private final String app;
        private final String path;
        private final String time;
        private final String screenshotBase64;
        private Image image;
        private boolean imageLoaded;

        public AlertRow(ViolationStore.Violation violation) {
            this.studentLabel = violation.studentLabel();
            this.studentRawName = violation.studentName();
            this.app = violation.detectedApp();
            this.path = violation.executablePath() == null ? "" : violation.executablePath();
            this.time = formatTime(violation.occurredAt());
            this.screenshotBase64 = violation.screenshotBase64();
        }

        public String getStudent() { return studentLabel; }
        public String getStudentRawName() { return studentRawName; }
        public String getApp() { return app; }
        public String getPath() { return path; }
        public String getTime() { return time; }

        public synchronized Image getImage() {
            if (!imageLoaded) {
                imageLoaded = true;
                if (screenshotBase64 != null && !screenshotBase64.isBlank()) {
                    try {
                        image = new Image(new ByteArrayInputStream(Base64.getDecoder().decode(screenshotBase64)));
                    } catch (Exception ignored) {
                        image = null;
                    }
                }
            }
            return image;
        }
    }

    public RoomMonitorPanel(Room room) {
        this.room = room;
        getStyleClass().add("room-monitor-panel");
        setSpacing(12);
        setPadding(new Insets(2, 0, 0, 0));

        // Responsive KPI Metric Cards
        FlowPane statsBar = buildStatsBar();

        allowedLabel.setWrapText(true);
        allowedLabel.getStyleClass().add("cred-note");
        refreshAllowedApps();

        // Priority Locked Students Alert Section
        lockedHeading.getStyleClass().add("locked-alert-heading");
        lockedSection.getStyleClass().add("locked-alert-card");
        lockedSection.setVisible(false);
        lockedSection.setManaged(false);
        renderLocked(List.of());

        // Live Status Banner
        bannerBox.setAlignment(Pos.CENTER_LEFT);
        bannerBox.getChildren().setAll(Icons.of(Icons.CHECK, 15, "icon-success"), bannerLabel);
        bannerBox.getStyleClass().add("monitor-banner-ok");

        // Search & Table Header Bar
        searchField.textProperty().addListener((obs, old, text) -> applyFilter(text));
        searchField.setPrefWidth(290);
        Label tableTitle = new Label("Realtime Violation & Evidence Log");
        tableTitle.getStyleClass().add("section-heading");
        HBox filterBar = new HBox(12, tableTitle, Ui.spacer(), searchField);
        filterBar.setAlignment(Pos.CENTER_LEFT);

        configureTable();
        VBox.setVgrow(table, Priority.ALWAYS);

        // Roster & Submissions dedicated tab pane
        rosterHeading.getStyleClass().add("panel-title");
        submissionsHeading.getStyleClass().add("panel-title");
        rosterSection.getStyleClass().add("roster-card");
        submissionsSection.getStyleClass().add("submission-card");
        renderRoster(List.of(), List.of());
        renderSubmissions(List.of());

        VBox rsContent = new VBox(16, rosterSection, submissionsSection);
        rsContent.setPadding(new Insets(2, 2, 16, 2));
        rosterAndSubmissionsPane = new ScrollPane(rsContent);
        rosterAndSubmissionsPane.setFitToWidth(true);
        rosterAndSubmissionsPane.getStyleClass().add("edge-to-edge");

        getChildren().setAll(statsBar, lockedSection, bannerBox, allowedLabel, filterBar, table);
    }

    public Node getRosterAndSubmissionsPane() {
        return rosterAndSubmissionsPane;
    }

    public IntegerProperty lockedCountProperty() {
        return lockedCount;
    }

    public IntegerProperty violationCountProperty() {
        return violationCount;
    }

    public IntegerProperty activeStudentCountProperty() {
        return activeStudentCount;
    }

    public IntegerProperty submissionCountProperty() {
        return submissionCount;
    }

    private FlowPane buildStatsBar() {
        VBox cardActive = buildMetricCard("Active Students", statActiveStudents, "metric-value-success");
        VBox cardInactive = buildMetricCard("Disconnected", statInactiveStudents, "metric-value-muted");
        VBox cardViolations = buildMetricCard("Violations", statViolations, "metric-value-danger");
        VBox cardLocked = buildMetricCard("Locked Now", statLocked, "metric-value-warn");
        VBox cardWeb = buildMetricCard("Website Policy", statWebsites, "metric-value-accent");

        FlowPane bar = new FlowPane(10, 10, cardActive, cardInactive, cardViolations, cardLocked, cardWeb);
        bar.setAlignment(Pos.CENTER_LEFT);
        Motion.staggerEntrance(List.of(cardActive, cardInactive, cardViolations, cardLocked, cardWeb));
        return bar;
    }

    private VBox buildMetricCard(String title, Label valLabel, String valueClass) {
        valLabel.getStyleClass().addAll("metric-value", valueClass);
        Label tLabel = new Label(title);
        tLabel.getStyleClass().add("metric-label");
        VBox box = new VBox(2, valLabel, tLabel);
        box.getStyleClass().add("metric-card");
        box.setMinWidth(134);
        return box;
    }

    private void configureTable() {
        TableColumn<AlertRow, String> studentCol = col("Student", AlertRow::getStudent, 175, "table-cell-strong");

        TableColumn<AlertRow, String> appCol = new TableColumn<>("Detected App / Website");
        appCol.setPrefWidth(230);
        appCol.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue() != null ? cell.getValue().getApp() : ""));
        appCol.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("table-cell-danger");
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(item);
                    setWrapText(true);
                    getStyleClass().add("table-cell-danger");
                }
            }
        });

        TableColumn<AlertRow, AlertRow> screenshotCol = new TableColumn<>("Evidence");
        screenshotCol.setPrefWidth(98);
        screenshotCol.setSortable(false);
        screenshotCol.setCellValueFactory(cell -> new SimpleObjectProperty<>(cell.getValue()));
        screenshotCol.setCellFactory(c -> new TableCell<>() {
            private final ImageView view = new ImageView();
            {
                view.setFitWidth(72);
                view.setFitHeight(42);
                view.setPreserveRatio(true);
                view.setSmooth(true);
                view.setStyle("-fx-cursor: hand;");
                Tooltip.install(view, new Tooltip("Click to inspect full screenshot"));
            }

            @Override
            protected void updateItem(AlertRow row, boolean empty) {
                super.updateItem(row, empty);
                Image img = (empty || row == null) ? null : row.getImage();
                if (img == null) {
                    setGraphic(null);
                    setText(empty ? null : "\u2014");
                    setOnMouseClicked(null);
                } else {
                    setText(null);
                    view.setImage(img);
                    setGraphic(view);
                    setOnMouseClicked(e -> showFullScreenshot(row, img));
                }
            }
        });

        TableColumn<AlertRow, AlertRow> actionCol = new TableColumn<>("Status & Quick Action");
        actionCol.setPrefWidth(250);
        actionCol.setSortable(false);
        actionCol.setCellValueFactory(cell -> new SimpleObjectProperty<>(cell.getValue()));
        actionCol.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(AlertRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }

                String rawName = row.getStudentRawName();
                LockStore.LockedStudent lock = activeLocks.get(rawName == null ? "" : rawName.toLowerCase(Locale.ROOT));

                // Only the most recent row (first occurrence) for a locked student shows the code & Unlock action.
                boolean isFirstOccurrence = true;
                int myIndex = getIndex();
                if (myIndex > 0 && getTableView() != null) {
                    List<AlertRow> items = getTableView().getItems();
                    for (int i = 0; i < myIndex && i < items.size(); i++) {
                        AlertRow earlier = items.get(i);
                        if (earlier != null && rawName != null
                                && rawName.equalsIgnoreCase(earlier.getStudentRawName())) {
                            isFirstOccurrence = false;
                            break;
                        }
                    }
                }

                if (lock != null && isFirstOccurrence) {
                    Label badge = new Label("LOCKED");
                    badge.getStyleClass().addAll("chip", "chip-danger");

                    Label codeLbl = new Label(lock.unlockCode());
                    codeLbl.getStyleClass().add("unlock-code-badge");
                    codeLbl.setTooltip(new Tooltip("6-character student unlock code"));

                    Button unlockBtn = new Button("Unlock");
                    unlockBtn.getStyleClass().addAll("primary", "sm");
                    Motion.press(unlockBtn);
                    unlockBtn.setOnAction(e -> {
                        unlockBtn.setDisable(true);
                        unlockStudent(rawName);
                    });

                    HBox box = new HBox(7, badge, codeLbl, unlockBtn);
                    box.setAlignment(Pos.CENTER_LEFT);
                    setGraphic(box);
                    setText(null);
                } else {
                    Label stateLbl = new Label(lock != null ? "Locked" : "Unlocked / Active");
                    stateLbl.getStyleClass().addAll("chip", lock != null ? "chip-danger" : "chip-success");
                    setGraphic(stateLbl);
                    setText(null);
                }
            }
        });

        TableColumn<AlertRow, String> pathCol = col("Executable / Target", AlertRow::getPath, 190, "table-cell-dim");
        TableColumn<AlertRow, String> timeCol = col("Time", AlertRow::getTime, 98, "table-cell-mono");

        table.getColumns().setAll(studentCol, appCol, screenshotCol, actionCol, pathCol, timeCol);
        table.setPlaceholder(new Label("No violations yet \u2014 waiting for student activity."));
        table.getStyleClass().add("violation-table");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    private void applyFilter(String text) {
        String query = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        filteredRows.setPredicate(row -> {
            if (query.isEmpty()) return true;
            return (row.getStudent() != null && row.getStudent().toLowerCase(Locale.ROOT).contains(query))
                    || (row.getApp() != null && row.getApp().toLowerCase(Locale.ROOT).contains(query))
                    || (row.getPath() != null && row.getPath().toLowerCase(Locale.ROOT).contains(query));
        });
    }

    public void setNotifier(Consumer<String> notifier) {
        this.notifier = notifier == null ? message -> { } : notifier;
    }

    public synchronized void startPolling() {
        if (poller != null) {
            return;
        }
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "room-violation-poller");
            t.setDaemon(true);
            return t;
        });
        poller.scheduleWithFixedDelay(this::poll, 0, POLL_SECONDS, TimeUnit.SECONDS);
        poller.scheduleWithFixedDelay(this::pollLocked, 0, POLL_SECONDS, TimeUnit.SECONDS);
        poller.scheduleWithFixedDelay(this::pollRoster, 0, POLL_SECONDS, TimeUnit.SECONDS);
        poller.scheduleWithFixedDelay(this::pollSubmissions, 0, 5, TimeUnit.SECONDS);
    }

    public synchronized void stopPolling() {
        if (poller != null) {
            poller.shutdownNow();
            poller = null;
        }
    }

    private void poll() {
        try {
            boolean first = !historyLoaded;
            List<ViolationStore.Violation> fresh = ViolationStore.listAfter(room.id(), lastSeenId);
            historyLoaded = true;
            if (fresh.isEmpty()) {
                return;
            }
            lastSeenId = fresh.get(fresh.size() - 1).id();

            List<AlertRow> freshRows = new ArrayList<>(fresh.size());
            for (ViolationStore.Violation v : fresh) {
                AlertRow row = new AlertRow(v);
                row.getImage();
                freshRows.add(row);
            }

            Platform.runLater(() -> {
                if (first) {
                    List<AlertRow> history = new ArrayList<>();
                    for (AlertRow r : freshRows) {
                        history.add(0, r);
                    }
                    allRows.setAll(history);
                    violationCount.set(allRows.size());
                    statViolations.setText(String.valueOf(allRows.size()));
                    setBannerState("monitor-banner-warn", Icons.WARNING, "icon-danger",
                            fresh.size() + (fresh.size() == 1 ? " violation" : " violations")
                                    + " recorded in this room \u2014 newest first.");
                } else {
                    for (int i = 0; i < freshRows.size(); i++) {
                        allRows.add(0, freshRows.get(i));
                        flashAlarm(fresh.get(i));
                    }
                    violationCount.set(allRows.size());
                    statViolations.setText(String.valueOf(allRows.size()));
                }
            });
        } catch (Exception ex) {
            System.err.println("[RoomMonitorPanel] Could not read flags: " + ex.getMessage());
        }
    }

    private void setBannerState(String boxClass, String iconPath, String iconClass, String text) {
        bannerLabel.setText(text);
        bannerBox.getChildren().setAll(Icons.of(iconPath, 15, iconClass), bannerLabel);
        bannerBox.getStyleClass().setAll(boxClass);
    }

    private void pollRoster() {
        try {
            List<RoomMember> all = RoomService.listAllMembers(room.id());
            List<RoomMember> active = new ArrayList<>();
            List<RoomMember> inactive = new ArrayList<>();
            for (RoomMember m : all) {
                if (m.isActive()) {
                    active.add(m);
                } else {
                    inactive.add(m);
                }
            }
            Platform.runLater(() -> {
                activeStudentCount.set(active.size());
                statActiveStudents.setText(String.valueOf(active.size()));
                statInactiveStudents.setText(String.valueOf(inactive.size()));
                renderRoster(active, inactive);
            });
        } catch (Exception ex) {
            System.err.println("[RoomMonitorPanel] Could not poll roster: " + ex.getMessage());
        }
    }

    private void renderRoster(List<RoomMember> active, List<RoomMember> inactive) {
        rosterHeading.setText("Student Roster (" + active.size() + " active, " + inactive.size() + " disconnected)");

        VBox activeBox = new VBox(7);
        HBox.setHgrow(activeBox, Priority.ALWAYS);
        StackPane activeDot = new StackPane();
        activeDot.getStyleClass().addAll("status-dot", "dot-live");
        if (!active.isEmpty()) {
            Motion.pulse(activeDot);
        }
        Label activeTitle = new Label("Connected (" + active.size() + ")");
        activeTitle.getStyleClass().add("status-text-ok");
        HBox activeHead = new HBox(7, activeDot, activeTitle);
        activeHead.setAlignment(Pos.CENTER_LEFT);
        activeBox.getChildren().add(activeHead);

        if (active.isEmpty()) {
            Label noActive = new Label("No students currently connected.");
            noActive.getStyleClass().add("panel-subtitle");
            activeBox.getChildren().add(noActive);
        } else {
            for (RoomMember m : active) {
                StackPane dot = new StackPane();
                dot.getStyleClass().addAll("status-dot", "dot-live");
                Label name = new Label(m.displayName());
                name.getStyleClass().add("cell-title");
                String roll = (m.rollNumber() != null && !m.rollNumber().isBlank() && !m.rollNumber().equals(m.displayName()))
                        ? "[" + m.rollNumber() + "]  \u00b7  " : "";
                Label meta = new Label(roll + "joined " + formatTime(m.joinedAt()));
                meta.getStyleClass().add("cell-subtitle");
                HBox row = new HBox(8, dot, name, Ui.spacer(), meta);
                row.setAlignment(Pos.CENTER_LEFT);
                row.getStyleClass().add("roster-row");
                activeBox.getChildren().add(row);
            }
        }

        VBox inactiveBox = new VBox(7);
        HBox.setHgrow(inactiveBox, Priority.ALWAYS);
        StackPane inactiveDot = new StackPane();
        inactiveDot.getStyleClass().addAll("status-dot", "dot-danger");
        Label inactiveTitle = new Label("Disconnected / Left (" + inactive.size() + ")");
        inactiveTitle.getStyleClass().add("status-text-bad");
        HBox inactiveHead = new HBox(7, inactiveDot, inactiveTitle);
        inactiveHead.setAlignment(Pos.CENTER_LEFT);
        inactiveBox.getChildren().add(inactiveHead);

        if (inactive.isEmpty()) {
            Label noInactive = new Label("All joined students are currently active.");
            noInactive.getStyleClass().add("panel-subtitle");
            inactiveBox.getChildren().add(noInactive);
        } else {
            for (RoomMember m : inactive) {
                StackPane dot = new StackPane();
                dot.getStyleClass().addAll("status-dot", "dot-danger");
                Label name = new Label(m.displayName());
                name.getStyleClass().add("cell-title");
                String roll = (m.rollNumber() != null && !m.rollNumber().isBlank() && !m.rollNumber().equals(m.displayName()))
                        ? "[" + m.rollNumber() + "]  \u00b7  " : "";
                String leftTime = m.leftAt() != null ? "left " + formatTime(m.leftAt()) : "disconnected";
                Label meta = new Label(roll + leftTime);
                meta.getStyleClass().add("status-text-bad");
                HBox row = new HBox(8, dot, name, Ui.spacer(), meta);
                row.setAlignment(Pos.CENTER_LEFT);
                row.getStyleClass().addAll("roster-row", "roster-row-disconnected");
                inactiveBox.getChildren().add(row);
            }
        }

        HBox columns = new HBox(16, activeBox, inactiveBox);
        rosterSection.getChildren().setAll(rosterHeading, columns);
    }

    private void pollLocked() {
        try {
            List<LockStore.LockedStudent> locked = LockStore.list(room.id());
            Platform.runLater(() -> {
                lockedCount.set(locked.size());
                statLocked.setText(String.valueOf(locked.size()));
                Map<String, LockStore.LockedStudent> map = new HashMap<>();
                for (LockStore.LockedStudent s : locked) {
                    map.put(s.studentName().toLowerCase(Locale.ROOT), s);
                }
                if (!map.equals(activeLocks)) {
                    activeLocks.clear();
                    activeLocks.putAll(map);
                    table.refresh();
                }

                List<String> names = locked.stream().map(LockStore.LockedStudent::studentName).toList();
                if (!names.equals(lockedNames)) {
                    lockedNames.setAll(names);
                    renderLocked(locked);
                }
            });
        } catch (Exception ex) {
            System.err.println("[RoomMonitorPanel] Could not read locked students: " + ex.getMessage());
        }
    }

    private void renderLocked(List<LockStore.LockedStudent> locked) {
        boolean wasVisible = lockedSection.isVisible();
        lockedSection.setVisible(!locked.isEmpty());
        lockedSection.setManaged(!locked.isEmpty());
        if (locked.isEmpty()) {
            lockedSection.getChildren().clear();
            return;
        }
        lockedHeading.setText(locked.size()
                + (locked.size() == 1 ? " student is currently locked" : " students are currently locked")
                + " \u2014 unlock remotely or share their 6-character unlock code:");

        HBox head = new HBox(8, Icons.of(Icons.LOCK, 15, "icon-danger"), lockedHeading);
        head.setAlignment(Pos.CENTER_LEFT);

        VBox rowsBox = new VBox(8);
        for (LockStore.LockedStudent s : locked) {
            Label name = new Label(s.studentName());
            name.getStyleClass().add("cell-title");

            String reasonText = s.reason() == null || s.reason().isBlank() ? "an unapproved app" : s.reason();
            Label detail = new Label("Opened " + reasonText + "  \u00b7  " + formatTime(s.lockedAt()));
            detail.getStyleClass().add("status-text-bad");
            VBox text = new VBox(2, name, detail);

            Label codeBadge = new Label("Code: " + s.unlockCode());
            codeBadge.getStyleClass().add("unlock-code-badge");

            Button unlock = Ui.primaryButton("Unlock Student", Icons.UNLOCK);
            unlock.getStyleClass().add("sm");
            unlock.setOnAction(e -> {
                unlock.setDisable(true);
                unlockStudent(s.studentName());
            });

            HBox row = new HBox(12, text, Ui.spacer(), codeBadge, unlock);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("locked-alert-row");
            rowsBox.getChildren().add(row);
        }
        lockedSection.getChildren().setAll(head, rowsBox);
        if (!wasVisible) {
            Motion.reveal(lockedSection);
        }
    }

    private void unlockStudent(String studentName) {
        Thread worker = new Thread(() -> {
            try {
                LockStore.unlock(room.id(), studentName);
            } catch (Exception ex) {
                System.err.println("[RoomMonitorPanel] Could not unlock " + studentName + ": " + ex.getMessage());
            }
            pollLocked();
        }, "unlock-student");
        worker.setDaemon(true);
        worker.start();
    }

    private void pollSubmissions() {
        try {
            List<SubmissionService.SubmissionRecord> subs = SubmissionService.listSubmissions(room.id());
            Platform.runLater(() -> {
                if (subs.equals(lastSubmissions)) {
                    return;
                }
                lastSubmissions = List.copyOf(subs);
                submissionCount.set(subs.size());
                renderSubmissions(subs);
            });
        } catch (Exception ex) {
            System.err.println("[RoomMonitorPanel] Could not poll submissions: " + ex.getMessage());
        }
    }

    private void renderSubmissions(List<SubmissionService.SubmissionRecord> subs) {
        submissionsHeading.setText("Exam Submissions (" + subs.size() + ")");

        if (subs.isEmpty()) {
            Label empty = new Label("No exam answers have been submitted yet.");
            empty.getStyleClass().add("panel-subtitle");
            submissionsSection.getChildren().setAll(submissionsHeading, empty);
            return;
        }

        Button downloadAllBtn = Ui.primaryButton("Download All (ZIP)", Icons.DOWNLOAD);
        downloadAllBtn.getStyleClass().add("sm");
        downloadAllBtn.setOnAction(e -> downloadAllSubmissions(subs, downloadAllBtn));

        HBox headerBar = new HBox(12, submissionsHeading, Ui.spacer(), downloadAllBtn);
        headerBar.setAlignment(Pos.CENTER_LEFT);

        VBox rows = new VBox(8);
        for (SubmissionService.SubmissionRecord sub : subs) {
            String nameDisplay = sub.studentName()
                    + (sub.rollNumber() != null && !sub.rollNumber().isBlank()
                        && !sub.rollNumber().equals(sub.studentName())
                       ? "  [" + sub.rollNumber() + "]" : "");
            Label nameLbl = new Label(nameDisplay);
            nameLbl.getStyleClass().add("cell-title");

            String resubText = sub.resubmittedCount() > 0
                    ? "  \u00b7  " + sub.resubmittedCount() + " resubmission(s)" : "";
            String exportName = SubmissionService.getSubmissionExportFileName(sub);
            Label metaLbl = new Label(exportName + "  \u00b7  "
                    + SubmissionService.formatSize(sub.fileSize())
                    + "  \u00b7  " + SubmissionService.formatTime(sub.submittedAt())
                    + resubText);
            metaLbl.getStyleClass().add("cell-subtitle");

            Button viewBtn = new Button("Preview", Icons.of(Icons.EYE, 13));
            viewBtn.getStyleClass().addAll("quiet", "sm");
            Motion.press(viewBtn);
            viewBtn.setOnAction(e -> showSubmissionTextDialog(sub));

            Button downloadBtn = Ui.primaryButton("Download", Icons.DOWNLOAD);
            downloadBtn.getStyleClass().add("sm");
            long subId = sub.id();
            downloadBtn.setOnAction(e -> downloadSubmission(subId, exportName, downloadBtn));

            HBox row = new HBox(10, new VBox(2, nameLbl, metaLbl), Ui.spacer(), viewBtn, downloadBtn);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("submission-row");
            rows.getChildren().add(row);
        }
        submissionsSection.getChildren().setAll(headerBar, rows);
    }

    private void downloadAllSubmissions(List<SubmissionService.SubmissionRecord> subs, Button btn) {
        if (subs == null || subs.isEmpty()) {
            return;
        }
        btn.setDisable(true);
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save All Submissions");
        chooser.setInitialFileName("Room_" + room.roomCode() + "_All_Submissions.zip");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("ZIP Archive (*.zip)", "*.zip"));
        java.io.File dest = chooser.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (dest == null) {
            btn.setDisable(false);
            return;
        }

        Thread worker = new Thread(() -> {
            try {
                byte[] zipBytes = SubmissionService.createSubmissionsZip(subs);
                java.nio.file.Files.write(dest.toPath(), zipBytes);
                Platform.runLater(() -> {
                    btn.setDisable(false);
                    Ui.toast(this, "Saved all " + subs.size() + " submissions to " + dest.getName(), true);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    btn.setDisable(false);
                    Ui.toast(this, "Download all failed: " + ex.getMessage(), false);
                });
            }
        }, "download-all-submissions");
        worker.setDaemon(true);
        worker.start();
    }

    private void downloadSubmission(long submissionId, String fileName, Button btn) {
        btn.setDisable(true);

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Submission");
        chooser.setInitialFileName(fileName);
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Source Code", "*.java", "*.py", "*.c", "*.cpp", "*.js"),
                new FileChooser.ExtensionFilter("Word Documents", "*.docx", "*.doc"),
                new FileChooser.ExtensionFilter("PDF Files", "*.pdf"),
                new FileChooser.ExtensionFilter("All Files", "*.*"));
        java.io.File dest = chooser.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (dest == null) {
            btn.setDisable(false);
            return;
        }

        Thread worker = new Thread(() -> {
            try {
                byte[] data = SubmissionService.downloadSubmission(submissionId);
                java.nio.file.Files.write(dest.toPath(), data);
                Platform.runLater(() -> {
                    btn.setDisable(false);
                    Ui.toast(this, "Saved submission to " + dest.getName(), true);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    btn.setDisable(false);
                    Ui.toast(this, "Download failed: " + ex.getMessage(), false);
                });
            }
        }, "submission-download");
        worker.setDaemon(true);
        worker.start();
    }

    private void showSubmissionTextDialog(SubmissionService.SubmissionRecord sub) {
        Stage popup = new Stage();
        popup.initModality(Modality.NONE);
        popup.setTitle(AppInfo.NAME + " \u2014 Submission Preview: " + sub.studentName());

        String rollText = (sub.rollNumber() != null && !sub.rollNumber().isBlank()) ? " [" + sub.rollNumber() + "]" : "";
        String revText = sub.resubmittedCount() > 0 ? " (Revision " + (sub.resubmittedCount() + 1) + ")" : "";
        Label title = new Label(sub.studentName() + rollText);
        title.getStyleClass().add("dialog-title");
        Label meta = new Label("Submitted " + SubmissionService.formatTime(sub.submittedAt()) + revText);
        meta.getStyleClass().add("dialog-message");

        Button closeBtn = new Button("Close");
        closeBtn.getStyleClass().add("quiet");
        Motion.press(closeBtn);
        closeBtn.setOnAction(e -> popup.close());

        HBox top = new HBox(12, new VBox(2, title, meta), Ui.spacer(), closeBtn);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("modal-header");

        TextArea preview = new TextArea("Loading submission text...");
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.getStyleClass().add("editor-textarea");
        VBox.setVgrow(preview, Priority.ALWAYS);

        VBox body = new VBox(preview);
        body.getStyleClass().add("modal-body");
        VBox.setVgrow(body, Priority.ALWAYS);

        VBox root = new VBox(top, body);
        root.getStyleClass().add("app-canvas");

        Scene scene = new Scene(root, 760, 540);
        Theme.styleWindow(popup, scene);
        popup.setScene(scene);
        popup.show();

        Thread worker = new Thread(() -> {
            String text = SubmissionService.loadSubmissionText(sub.id());
            Platform.runLater(() -> preview.setText(text == null || text.isBlank() ? "(Empty or non-text submission)" : text));
        }, "load-sub-text");
        worker.setDaemon(true);
        worker.start();
    }

    public void refreshAllowedApps() {
        try {
            List<AllowedApp> fresh = RoomLookup.loadAllowedApps(room.id());
            String text = "Permitted apps: " + (fresh.isEmpty()
                    ? "None yet (add apps in the Allowed Applications tab; " + AppInfo.NAME + " itself is always permitted)"
                    : String.join(", ", fresh.stream().map(AllowedApp::describe).toList())
                    + "  \u00b7  " + AppInfo.NAME + " itself is always permitted");

            UrlAllowlistPolicy policy = RoomUrlPolicyService.loadPolicy(room.id());
            String webSummary = (policy != null && policy.enabled())
                    ? policy.rules().size() + (policy.rules().size() == 1 ? " site" : " sites")
                    : "Open";

            Platform.runLater(() -> {
                allowedLabel.setText(text);
                statWebsites.setText(webSummary);
            });
        } catch (Exception ignored) {
        }
    }

    private void flashAlarm(ViolationStore.Violation v) {
        String pathInfo = v.executablePath() != null && !v.executablePath().isBlank()
                ? " (" + v.executablePath() + ")" : "";
        setBannerState("monitor-banner-alarm", Icons.SHIELD_ALERT, "icon-on-danger",
                "VIOLATION: " + v.studentLabel() + " opened " + v.detectedApp() + pathInfo);
        Motion.shake(bannerBox);
        try {
            Toolkit.getDefaultToolkit().beep();
        } catch (Exception ignored) {
        }
        notifier.accept(v.studentLabel() + " opened " + v.detectedApp());
    }

    private void showFullScreenshot(AlertRow row, Image image) {
        Stage popup = new Stage();
        popup.initModality(Modality.NONE);
        popup.setTitle(AppInfo.NAME + " \u2014 Evidence Capture: " + row.getStudent());

        ImageView full = new ImageView(image);
        full.setPreserveRatio(true);
        full.setFitWidth(Math.min(1100, Math.max(700, image.getWidth())));

        Label title = new Label(row.getStudent() + "  \u00b7  " + row.getApp());
        title.getStyleClass().add("dialog-title");
        Label meta = new Label("Captured at " + row.getTime());
        meta.getStyleClass().add("dialog-message");

        Button closeBtn = new Button("Close");
        closeBtn.getStyleClass().add("quiet");
        Motion.press(closeBtn);
        closeBtn.setOnAction(e -> popup.close());

        HBox top = new HBox(12, new VBox(2, title, meta), Ui.spacer(), closeBtn);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("modal-header");

        StackPane imgWrap = new StackPane(full);
        imgWrap.setPadding(new Insets(16));
        VBox.setVgrow(imgWrap, Priority.ALWAYS);

        VBox root = new VBox(top, imgWrap);
        root.getStyleClass().add("app-canvas");

        Scene scene = new Scene(root);
        Theme.styleWindow(popup, scene);
        popup.setScene(scene);
        popup.show();
    }

    private static String formatTime(Instant at) {
        boolean today = at.atZone(ZONE).toLocalDate().equals(LocalDate.now(ZONE));
        return (today ? TIME_TODAY : TIME_OTHER_DAY).format(at);
    }

    private static TableColumn<AlertRow, String> col(String title, Function<AlertRow, String> extractor,
                                                     double width, String styleClass) {
        TableColumn<AlertRow, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue() != null ? extractor.apply(cell.getValue()) : ""));
        column.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove(styleClass);
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(item);
                    getStyleClass().add(styleClass);
                }
            }
        });
        column.setPrefWidth(width);
        return column;
    }
}
