package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.apps.AppLauncher;
import com.examworkspace.browser.ManagedChromeLauncher;
import com.examworkspace.browser.UrlAllowlistPolicy;
import com.examworkspace.model.AppEntry;
import com.examworkspace.model.Room;
import com.examworkspace.model.Student;
import com.examworkspace.monitor.LockStore;
import com.examworkspace.monitor.StudentRoomMonitor;
import com.examworkspace.room.RoomUrlPolicyService;
import com.examworkspace.room.StudentRoomService;
import com.examworkspace.screenshare.ScreenShareClient;
import com.examworkspace.screenshare.ScreenShareSession;
import com.examworkspace.screenshare.ScreenShareSessionStore;
import com.examworkspace.screenshare.ScreenShareWindow;
import com.examworkspace.submission.SubmissionService;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

public class StudentRoomView extends StudentShell implements ExamWorkspaceApp.Leavable {

    private final StudentRoomService rooms;
    private final Room room;
    private final ExamWorkspaceApp app;
    private final Student student;

    private final ObservableList<AppEntry> apps = FXCollections.observableArrayList();
    private final FilteredList<AppEntry> visibleApps = new FilteredList<>(apps, app -> true);
    private final ListView<AppEntry> appList = new ListView<>(visibleApps);

    private final StackPane mainContentStack = new StackPane();
    private final VBox appsArea = new VBox(10);
    private final VBox websiteArea = new VBox(12);
    private final VBox emptyAppsArea;

    private final Label subtitle = new Label();
    private final Label selectionLabel = new Label();
    private final TextField search = Ui.searchField("Search allowed apps...");
    private final SegmentedTabs segmentTabs = new SegmentedTabs();
    private ExamEditorPanel examEditorPanel;

    private UrlAllowlistPolicy currentUrlPolicy = UrlAllowlistPolicy.disabled();

    // Lock screen: shown the instant StudentRoomMonitor reports a lock
    private final StackPane lockOverlay = new StackPane();
    private VBox lockCard;
    private final Label lockReasonLabel = new Label();
    private final TextField codeField = new TextField();
    private final Label codeError = new Label();
    private volatile boolean locked = false;
    private StudentRoomMonitor monitor;
    private Button leaveButton;
    private volatile boolean exitAllowed = false;
    private int wrongCodeAttempts = 0;
    private long codeLockedUntil = 0;

    private ScreenShareClient screenShareClient;
    private ScreenShareWindow screenShareWindow;
    private ScheduledExecutorService screenSharePoller;
    private ScreenShareSession currentShareSession;

    private SubmissionPanel submissionPanel;

    public StudentRoomView(ExamWorkspaceApp app, Room room, Student student) {
        super(app, student, room.name());
        this.app = app;
        this.rooms = new StudentRoomService();
        this.room = room;
        this.student = student;

        Hyperlink crumb = new Hyperlink("Available rooms");
        crumb.setOnAction(e -> {
            if (!exitAllowed) {
                Ui.toast(this, "The teacher has not allowed students to exit the exam workspace yet.", false);
                return;
            }
            leaveRoom();
            app.showStudentDashboard(student);
        });
        Label crumbSeparator = new Label("/");
        Label crumbCurrent = new Label(room.name());
        crumbCurrent.getStyleClass().add("breadcrumb-current");
        HBox breadcrumb = new HBox(6, crumb, crumbSeparator, crumbCurrent);
        breadcrumb.setAlignment(Pos.CENTER_LEFT);
        breadcrumb.getStyleClass().add("breadcrumb");

        Label title = new Label(room.name());
        title.getStyleClass().add("page-title");
        subtitle.getStyleClass().add("page-subtitle");

        Label roomCodeChip = new Label(room.roomCode());
        roomCodeChip.getStyleClass().add("room-code-pill");

        search.textProperty().addListener((obs, old, text) -> applyFilter(text));

        leaveButton = new Button("Leave room", Icons.of(Icons.LOCK, 14));
        leaveButton.getStyleClass().addAll("quiet", "sm");
        leaveButton.setDisable(true);
        Motion.press(leaveButton);
        leaveButton.setOnAction(e -> {
            if (!exitAllowed) {
                Ui.toast(this, "The teacher has not allowed students to exit the exam workspace yet.", false);
                return;
            }
            leaveRoom();
            app.showStudentDashboard(student);
        });

        HBox titleBox = new HBox(10, title, roomCodeChip);
        titleBox.setAlignment(Pos.CENTER_LEFT);

        HBox header = new HBox(12,
                new VBox(3, breadcrumb, titleBox, subtitle), Ui.spacer(), search, leaveButton);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("page-header");

        emptyAppsArea = Ui.emptyState(Icons.APPS, "No apps allowed yet",
                "Your teacher has not added any programs to this room. Check back once they finish setup.");

        // Secure in-app exam editor
        examEditorPanel = new ExamEditorPanel(room, studentDisplayName(),
                student != null && student.username() != null ? student.username() : "");

        // Animated Segmented Tabs
        segmentTabs.addTab("apps", "Allowed Applications", Icons.APPS);
        segmentTabs.addTab("websites", "Allowed Websites", Icons.GLOBE);
        segmentTabs.addTab("editor", "Answer Sheet & Editor", Icons.EDIT_DOC);
        segmentTabs.setOnSelect((idx, dir) -> {
            Node target;
            if (idx == 0) {
                target = apps.isEmpty() ? emptyAppsArea : appsArea;
                search.setVisible(!apps.isEmpty());
                search.setManaged(!apps.isEmpty());
            } else if (idx == 1) {
                renderWebsiteSection();
                target = websiteArea;
                search.setVisible(false);
                search.setManaged(false);
            } else {
                target = examEditorPanel;
                search.setVisible(false);
                search.setManaged(false);
            }
            mainContentStack.getChildren().setAll(target);
            Motion.tabSwitch(target, dir);
        });

        // Apps List setup
        appList.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        appList.setCellFactory(view -> new AppRow());
        appList.getStyleClass().add("app-list");
        appList.setPlaceholder(new Label("No app in this room matches your search."));
        VBox.setVgrow(appList, Priority.ALWAYS);

        selectionLabel.getStyleClass().add("selection-count");
        Button launchSelected = Ui.primaryButton("Launch", Icons.PLAY);
        launchSelected.getStyleClass().add("sm");
        launchSelected.setOnAction(e -> launch(List.copyOf(appList.getSelectionModel().getSelectedItems())));

        HBox selectionBar = new HBox(8, selectionLabel, Ui.spacer(), launchSelected);
        selectionBar.setAlignment(Pos.CENTER_LEFT);
        selectionBar.getStyleClass().add("selection-bar");
        selectionBar.visibleProperty().bind(Bindings.isNotEmpty(appList.getSelectionModel().getSelectedItems()));
        selectionBar.managedProperty().bind(selectionBar.visibleProperty());
        appList.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<AppEntry>) change -> {
                    int count = appList.getSelectionModel().getSelectedItems().size();
                    selectionLabel.setText(count == 1 ? "1 app selected" : count + " apps selected");
                });

        appsArea.getChildren().setAll(appList, selectionBar);
        mainContentStack.getChildren().setAll(appsArea);

        VBox fullContent = new VBox(12, segmentTabs, mainContentStack);
        VBox.setVgrow(mainContentStack, Priority.ALWAYS);

        buildLockOverlay();
        checkInitialLock();

        StackPane roomStack = new StackPane(fullContent, lockOverlay);
        setPage(header, roomStack);
        refresh();

        // Foreground-app check: actively monitors foreground process & address bar
        this.monitor = new StudentRoomMonitor(
                room.id(),
                student == null || student.id() == 0 ? null : student.id(),
                studentDisplayName(),
                message -> Platform.runLater(() -> Ui.toast(this, message, false)),
                message -> Platform.runLater(() -> Ui.toast(this, message, false)),
                appName -> Platform.runLater(() -> showLockOverlay(appName)));

        sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene != null) {
                app.enterExamLockdown();
                monitor.start();
                // The input guard uses the room's own allowed-app rules to decide which
                // windows may sit in front of the exam window.
                SystemInputGuard.setAppJudge(monitor::verdictFor);
                SystemInputGuard.setBlockedListener(monitor::noteBlockedAttempt);
                startAppListRefresh();
                startLockPolling();
                startScreenSharePolling();
            } else {
                SystemInputGuard.setAppJudge(null);
                SystemInputGuard.setBlockedListener(null);
                app.exitExamLockdown();
                monitor.stop();
                stopAppListRefresh();
                stopLockPolling();
                stopScreenSharePolling();
                if (examEditorPanel != null) examEditorPanel.stop();
                if (submissionPanel != null) submissionPanel.stopRefresh();
                leaveRoom();
            }
        });
    }

    private String studentDisplayName() {
        return student == null || student.fullName().isBlank() ? "Student" : student.fullName();
    }

    @Override
    public void leaveRoom() {
        rooms.leave(room.id());
        SubmissionService.cleanupStudentLocalWorkspace(room.roomCode(), studentDisplayName());
    }

    private ScheduledExecutorService appListRefresher;

    private void startAppListRefresh() {
        if (appListRefresher != null) {
            return;
        }
        appListRefresher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "room-student-refresher");
            t.setDaemon(true);
            return t;
        });
        appListRefresher.scheduleWithFixedDelay(() -> {
            try {
                List<AppEntry> loaded = rooms.listApps(room);
                UrlAllowlistPolicy loadedPolicy = RoomUrlPolicyService.loadPolicy(room.id());
                Platform.runLater(() -> {
                    if (!loaded.equals(apps)) {
                        applyLoadedApps(loaded);
                    }
                    if (loadedPolicy != null && !loadedPolicy.equals(currentUrlPolicy)) {
                        currentUrlPolicy = loadedPolicy;
                        updateSubtitle();
                        if (segmentTabs.getSelectedIndex() == 1) {
                            renderWebsiteSection();
                        }
                    }
                });
            } catch (RuntimeException ignored) {
            }
        }, 3, 3, TimeUnit.SECONDS);
    }

    private void stopAppListRefresh() {
        if (appListRefresher != null) {
            appListRefresher.shutdownNow();
            appListRefresher = null;
        }
    }

    private void applyFilter(String text) {
        String query = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        visibleApps.setPredicate(entry -> query.isEmpty()
                || entry.name().toLowerCase(Locale.ROOT).contains(query)
                || entry.launchTarget().toLowerCase(Locale.ROOT).contains(query));
    }

    private void refresh() {
        try {
            applyLoadedApps(rooms.listApps(room));
            currentUrlPolicy = RoomUrlPolicyService.loadPolicy(room.id());
            updateSubtitle();
        } catch (RuntimeException ex) {
            System.err.println("[StudentRoomView] Failed to refresh: " + ex.getMessage());
            if (apps.isEmpty()) {
                mainContentStack.getChildren().setAll(emptyAppsArea);
            }
        }
    }

    private void applyLoadedApps(List<AppEntry> loaded) {
        apps.setAll(loaded);
        segmentTabs.setBadge(0, String.valueOf(loaded.size()), false);
        updateSubtitle();
        if (segmentTabs.getSelectedIndex() == 0) {
            boolean isEmpty = loaded.isEmpty();
            mainContentStack.getChildren().setAll(isEmpty ? emptyAppsArea : appsArea);
            search.setVisible(!isEmpty);
            search.setManaged(!isEmpty);
        }
    }

    private void updateSubtitle() {
        int appCount = apps.size();
        String appText = appCount == 1 ? "1 app allowed" : appCount + " apps allowed";

        String webText;
        if (currentUrlPolicy != null && currentUrlPolicy.enabled()) {
            int ruleCount = currentUrlPolicy.rules().size();
            webText = ruleCount == 1 ? "1 website allowed (Restrictions Active)"
                    : ruleCount + " websites allowed (Restrictions Active)";
            segmentTabs.setBadge(1, String.valueOf(ruleCount), false);
        } else {
            webText = "Open Web Access (No site restrictions)";
            segmentTabs.setBadge(1, "Open", false);
        }
        subtitle.setText(appText + "  \u00b7  " + webText);
    }

    // ── Websites & URLs Section ──────────────────────────────────────────────

    private void renderWebsiteSection() {
        websiteArea.getChildren().clear();

        if (currentUrlPolicy == null || !currentUrlPolicy.enabled()) {
            HBox headRow = new HBox(9, Icons.of(Icons.GLOBE, 18, "icon-accent"), new Label("General Web Browsing Allowed"));
            headRow.setAlignment(Pos.CENTER_LEFT);
            ((Label) headRow.getChildren().get(1)).getStyleClass().add("panel-title");

            Label desc = new Label("The teacher has not placed URL restrictions on this room. "
                    + "If web browsers (Chrome, Edge, Firefox, etc.) are in your allowed apps list, you can browse the web.");
            desc.setWrapText(true);
            desc.getStyleClass().add("panel-subtitle");

            VBox openBox = new VBox(8, headRow, desc);
            openBox.getStyleClass().add("policy-banner-open");
            websiteArea.getChildren().add(openBox);
            return;
        }

        HBox badgeRow = new HBox(8, Icons.of(Icons.SHIELD, 15, "icon-success"), new Label("WEBSITE ALLOWLIST ENFORCED"));
        badgeRow.setAlignment(Pos.CENTER_LEFT);
        ((Label) badgeRow.getChildren().get(1)).getStyleClass().add("status-text-ok");

        Label explanation = new Label("You are ONLY permitted to open the approved websites listed below in your browser. "
                + "Navigating to any other website is detected immediately and will lock your workspace.");
        explanation.setWrapText(true);
        explanation.getStyleClass().add("panel-subtitle");

        VBox banner = new VBox(6, badgeRow, explanation);
        banner.getStyleClass().add("policy-banner-enforced");
        websiteArea.getChildren().add(banner);

        List<UrlAllowlistPolicy.Rule> rules = currentUrlPolicy.rules();
        if (rules.isEmpty()) {
            HBox warnRow = new HBox(8, Icons.of(Icons.WARNING, 16, "icon-warn"), new Label("All external websites are currently blocked"));
            warnRow.setAlignment(Pos.CENTER_LEFT);
            ((Label) warnRow.getChildren().get(1)).getStyleClass().add("status-text-warn");

            Label warnMsg = new Label("The website allowlist is active, but no websites have been added by your teacher yet. "
                    + "All web surfing will trigger a violation until permitted websites are added.");
            warnMsg.setWrapText(true);
            warnMsg.getStyleClass().add("panel-subtitle");

            VBox noRules = new VBox(8, warnRow, warnMsg);
            noRules.getStyleClass().add("policy-banner-warn");
            websiteArea.getChildren().add(noRules);
            return;
        }

        Label listHeading = new Label("APPROVED WEBSITES (" + rules.size() + ")");
        listHeading.getStyleClass().add("section-heading");
        websiteArea.getChildren().add(listHeading);

        VBox cards = new VBox(8);
        for (UrlAllowlistPolicy.Rule rule : rules) {
            cards.getChildren().add(buildWebsiteCard(rule));
        }

        ScrollPane scroll = new ScrollPane(cards);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("edge-to-edge");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        websiteArea.getChildren().add(scroll);
    }

    private HBox buildWebsiteCard(UrlAllowlistPolicy.Rule rule) {
        String match = rule.match() == null ? "" : rule.match();
        String displayUrl = match;
        if (!displayUrl.startsWith("http://") && !displayUrl.startsWith("https://")) {
            displayUrl = "https://" + displayUrl;
        }

        StackPane iconTile = new StackPane(Icons.of(Icons.GLOBE, 16, "icon-accent"));
        iconTile.getStyleClass().add("hero-feature-icon");

        Label hostLabel = new Label(match);
        hostLabel.getStyleClass().add("cell-title");

        String typeDesc;
        String chipText;
        switch (rule.type()) {
            case HOST -> {
                typeDesc = "Permits " + match + " and all subdomains (including www." + match + ")";
                chipText = "Domain + Subdomains";
            }
            case PATH_PREFIX -> {
                typeDesc = "Permits access to this specific path prefix";
                chipText = "Specific Section";
            }
            case EXACT_URL -> {
                typeDesc = "Permits only this exact page";
                chipText = "Exact Page";
            }
            case ORIGIN -> {
                typeDesc = "Permits this exact origin scheme + host + port";
                chipText = "Origin";
            }
            default -> {
                typeDesc = "Approved website";
                chipText = "Allowed";
            }
        }

        Label descLabel = new Label(typeDesc);
        descLabel.getStyleClass().add("cell-subtitle");

        VBox details = new VBox(2, hostLabel, descLabel);
        HBox.setHgrow(details, Priority.ALWAYS);

        Label chip = new Label(chipText);
        chip.getStyleClass().addAll("chip", "chip-accent");

        final String finalTarget = displayUrl;
        Button copyBtn = new Button("Copy", Icons.of(Icons.COPY, 13));
        copyBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(copyBtn);
        copyBtn.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(finalTarget);
            Clipboard.getSystemClipboard().setContent(content);
            Ui.toast(this, "Copied URL to clipboard: " + finalTarget, true);
        });

        Button openBtn = Ui.primaryButton("Open", Icons.CHEVRON_RIGHT);
        openBtn.getStyleClass().add("sm");
        openBtn.setOnAction(e -> openUrlInBrowser(finalTarget));

        HBox card = new HBox(12, iconTile, details, chip, copyBtn, openBtn);
        card.setAlignment(Pos.CENTER_LEFT);
        card.getStyleClass().add("website-card");
        return card;
    }

    private void openUrlInBrowser(String url) {
        try {
            SystemInputGuard.noteStudentLaunch();
            boolean opened = ManagedChromeLauncher.openSecureExamUrl(url);
            if (opened) {
                Ui.toast(this, "Opening " + url + " in secured exam browser", true);
            } else {
                // Secured exam browser (Chrome) is missing or failed to start. Fall back to
                // the default browser -- the website allowlist monitor still checks it --
                // but say so honestly instead of claiming the secured browser opened.
                System.err.println("[StudentRoomView] secured exam browser unavailable -- opening "
                        + url + " in the default browser");
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(new URI(url));
                } else {
                    new ProcessBuilder("cmd", "/c", "start", "", url).start();
                }
                Ui.toast(this, "Secured exam browser is not available on this PC \u2014 opened " + url
                        + " in your default browser. Only approved websites are allowed.", false);
            }
        } catch (Exception ex) {
            Ui.toast(this, "Could not open browser: " + ex.getMessage(), false);
        }
    }

    // ── Lock Screen Overlay ──────────────────────────────────────────────────

    private void buildLockOverlay() {
        StackPane iconBadge = new StackPane(Icons.of(Icons.LOCK, 26, "icon-danger"));
        iconBadge.getStyleClass().add("lock-icon-badge");

        Label heading = new Label("Workspace Locked");
        heading.getStyleClass().add("lock-title");

        lockReasonLabel.setWrapText(true);
        lockReasonLabel.setMaxWidth(450);
        lockReasonLabel.getStyleClass().add("lock-reason-box");
        lockReasonLabel.setAlignment(Pos.CENTER);

        Label ssNotice = new Label("Evidence recorded: a screenshot was delivered to your teacher's Live Monitor.");
        ssNotice.setWrapText(true);
        ssNotice.setMaxWidth(440);
        ssNotice.setAlignment(Pos.CENTER);
        ssNotice.getStyleClass().add("cred-note");

        Label waiting = new Label("Ask your teacher to unlock your workspace remotely,\n"
                + "or enter the unique 6-character unlock code provided by your teacher.");
        waiting.setWrapText(true);
        waiting.setMaxWidth(440);
        waiting.setAlignment(Pos.CENTER);
        waiting.getStyleClass().add("panel-subtitle");

        codeField.setPromptText("Enter 6-character unlock code");
        codeField.setMaxWidth(270);
        codeField.setAlignment(Pos.CENTER);
        codeField.getStyleClass().add("lock-code-field");

        codeError.getStyleClass().add("error-label");
        codeError.setWrapText(true);
        codeError.setMaxWidth(380);
        codeError.setVisible(false);
        codeError.managedProperty().bind(codeError.visibleProperty());

        Button submit = new Button("Unlock Workspace", Icons.of(Icons.UNLOCK, 15, "icon-on-danger"));
        submit.getStyleClass().addAll("danger-solid", "lg");
        submit.setDefaultButton(true);
        Motion.press(submit);
        submit.setOnAction(e -> submitUnlockCode());
        codeField.setOnAction(e -> submitUnlockCode());

        lockCard = new VBox(14, iconBadge, heading, lockReasonLabel, ssNotice, waiting, codeField, submit, codeError);
        lockCard.setAlignment(Pos.CENTER);
        lockCard.setMaxWidth(500);
        lockCard.setMaxHeight(VBox.USE_PREF_SIZE);
        lockCard.getStyleClass().add("lock-card");

        lockOverlay.getChildren().setAll(lockCard);
        lockOverlay.setAlignment(Pos.CENTER);
        lockOverlay.getStyleClass().add("lock-overlay");
        lockOverlay.setFocusTraversable(true);
        lockOverlay.setOnMouseClicked(javafx.event.Event::consume);
        lockOverlay.setVisible(false);
        lockOverlay.setManaged(false);
    }

    private void checkInitialLock() {
        try {
            java.util.Optional<LockStore.LockedStudent> lock = LockStore.findLock(room.id(), studentDisplayName());
            if (lock.isPresent() || LockStore.hasLocalLock(room.id(), studentDisplayName())) {
                String reason = (lock.isPresent() && lock.get().reason() != null && !lock.get().reason().isBlank())
                        ? lock.get().reason()
                        : "an unapproved application or website";
                showLockOverlay(reason);
            }
        } catch (SQLException | RuntimeException ex) {
            if (LockStore.hasLocalLock(room.id(), studentDisplayName())) {
                showLockOverlay("an unapproved application or website");
            }
        }
    }

    private void showLockOverlay(String reason) {
        locked = true;
        if (monitor != null) {
            monitor.setLocked(true);
        }
        lockReasonLabel.setText("Violation: You opened \"" + reason + "\", which is not permitted.");
        codeField.clear();
        codeError.setVisible(false);
        lockOverlay.setVisible(true);
        lockOverlay.setManaged(true);
        if (lockCard != null) {
            Motion.modalEnter(lockCard);
        }
        if (leaveButton != null) {
            leaveButton.setDisable(true);
        }
        Platform.runLater(codeField::requestFocus);
    }

    private void hideLockOverlay() {
        locked = false;
        if (monitor != null) {
            monitor.setLocked(false);
        }
        codeError.setVisible(false);
        codeError.setText("");
        codeField.clear();
        wrongCodeAttempts = 0;
        codeLockedUntil = 0;
        lockOverlay.setVisible(false);
        lockOverlay.setManaged(false);
        if (leaveButton != null) {
            leaveButton.setDisable(!exitAllowed);
        }
    }

    private void submitUnlockCode() {
        long now = System.currentTimeMillis();
        if (now < codeLockedUntil) {
            long secondsLeft = (codeLockedUntil - now + 999) / 1000;
            codeError.setText("Too many wrong attempts. Try again in " + secondsLeft + "s.");
            codeError.setVisible(true);
            Motion.shake(lockCard);
            return;
        }
        String entered = codeField.getText() == null ? "" : codeField.getText().trim();
        if (entered.isBlank()) {
            codeError.setText("Please enter the code from your teacher.");
            codeError.setVisible(true);
            Motion.shake(lockCard);
            return;
        }

        codeField.setDisable(true);
        Thread worker = new Thread(() -> {
            boolean ok = false;
            try {
                ok = LockStore.tryUnlockWithCode(room.id(), studentDisplayName(), entered);
            } catch (SQLException | RuntimeException ex) {
                ok = false;
            }

            if (!ok) {
                if (LockStore.checkLocalUnlockCode(room.id(), studentDisplayName(), entered)) {
                    ok = true;
                    LockStore.clearLocalLock(room.id(), studentDisplayName());
                }
            }

            boolean finalOk = ok;
            Platform.runLater(() -> {
                codeField.setDisable(false);
                if (finalOk) {
                    wrongCodeAttempts = 0;
                    codeError.setVisible(false);
                    codeError.setText("");
                    hideLockOverlay();
                    Ui.toast(this, "Unlocked. You may continue your exam.", true);
                } else {
                    wrongCodeAttempts++;
                    if (wrongCodeAttempts >= 5) {
                        codeLockedUntil = System.currentTimeMillis() + 30_000;
                        wrongCodeAttempts = 0;
                        codeError.setText("Too many wrong attempts. Try again in 30 seconds.");
                    } else {
                        codeError.setText("Invalid code or password. Please verify with your teacher.");
                    }
                    codeError.setVisible(true);
                    Motion.shake(lockCard);
                    codeField.clear();
                    codeField.requestFocus();
                }
            });
        }, "unlock-code-submit");
        worker.setDaemon(true);
        worker.start();
    }

    private ScheduledExecutorService lockPoller;

    private void startLockPolling() {
        if (lockPoller != null) {
            return;
        }
        lockPoller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "room-lock-poller");
            t.setDaemon(true);
            return t;
        });
        lockPoller.scheduleWithFixedDelay(() -> {
            try { rooms.heartbeat(room.id(), studentDisplayName()); } catch (Exception ignored) {}
            try {
                boolean currentExit = rooms.isExitAllowed(room.id());
                if (currentExit != exitAllowed) {
                    exitAllowed = currentExit;
                    Platform.runLater(() -> {
                        if (leaveButton != null && !locked) {
                            leaveButton.setDisable(!exitAllowed);
                            leaveButton.setGraphic(Icons.of(exitAllowed ? Icons.LOGOUT : Icons.LOCK, 14));
                        }
                        if (exitAllowed) {
                            app.exitExamLockdown();
                            Ui.toast(this, "The teacher has allowed students to exit. Lockdown mode released.", true);
                        } else {
                            app.enterExamLockdown();
                            Ui.toast(this, "The teacher has locked the exam. Fullscreen lockdown enabled.", false);
                        }
                    });
                }

                java.util.Optional<LockStore.LockedStudent> lock = LockStore.findLock(room.id(), studentDisplayName());
                boolean stillLocked = lock.isPresent();
                if (!locked && stillLocked) {
                    String reason = (lock.isPresent() && lock.get().reason() != null && !lock.get().reason().isBlank())
                            ? lock.get().reason()
                            : "an unapproved application or website";
                    Platform.runLater(() -> showLockOverlay(reason));
                } else if (locked && !stillLocked) {
                    LockStore.clearLocalLock(room.id(), studentDisplayName());
                    Platform.runLater(() -> {
                        hideLockOverlay();
                        Ui.toast(this, "Your teacher unlocked you. You can continue.", true);
                    });
                }
            } catch (SQLException | RuntimeException ignored) {
                if (!locked && LockStore.hasLocalLock(room.id(), studentDisplayName())) {
                    Platform.runLater(() -> showLockOverlay("an unapproved application or website"));
                }
            }
        }, 0, 2, TimeUnit.SECONDS);
    }

    private void stopLockPolling() {
        if (lockPoller != null) {
            lockPoller.shutdownNow();
            lockPoller = null;
        }
    }

    private void launch(List<AppEntry> chosen) {
        // Every selected app gets its own try: one missing or failing app no longer
        // stops the rest of the selection from opening.
        List<String> started = new java.util.ArrayList<>();
        List<String> notInstalled = new java.util.ArrayList<>();
        for (AppEntry entry : chosen) {
            if (!AppLauncher.isAvailable(entry)) {
                notInstalled.add(entry.name());
                continue;
            }
            try {
                SystemInputGuard.noteStudentLaunch();
                AppLauncher.launch(entry);
                started.add(entry.name());
            } catch (IOException ex) {
                Ui.showError(this, "Could not launch " + entry.name(), ex);
            }
        }
        if (!notInstalled.isEmpty()) {
            String names = "\u201c" + String.join("\u201d, \u201c", notInstalled) + "\u201d";
            Ui.toast(this, names + (notInstalled.size() == 1 ? " is" : " are")
                    + " allowed for this room, but not installed on this PC. Please contact your supervisor if you need "
                    + (notInstalled.size() == 1 ? "it." : "them."), false);
        } else if (started.size() == 1) {
            Ui.toast(this, "Starting " + started.getFirst(), true);
        } else if (started.size() > 1) {
            Ui.toast(this, "Starting " + started.size() + " apps", true);
        }
    }

    private final class AppRow extends ListCell<AppEntry> {

        private final AppGlyph glyph = new AppGlyph(34);
        private final Label name = new Label();
        private final Label target = new Label();
        private final Label kind = new Label();
        private final Button launch = Ui.iconButton(Icons.PLAY, "Launch now");
        private final HBox box;

        private AppEntry current;

        AppRow() {
            name.getStyleClass().add("cell-title");
            target.getStyleClass().add("cell-subtitle");
            kind.getStyleClass().add("chip");

            launch.setOnAction(e -> {
                if (current != null) {
                    StudentRoomView.this.launch(List.of(current));
                }
            });

            VBox text = new VBox(2, name, target);
            text.setMinWidth(0);
            HBox.setHgrow(text, Priority.ALWAYS);

            box = new HBox(12, glyph, text, kind, launch);
            box.setAlignment(Pos.CENTER_LEFT);
            box.getStyleClass().add("app-row");
        }

        @Override
        protected void updateItem(AppEntry app, boolean empty) {
            super.updateItem(app, empty);
            current = empty ? null : app;
            if (empty || app == null) {
                setGraphic(null);
                return;
            }
            glyph.setApp(app);
            name.setText(app.name());
            target.setText(app.launchTarget());
            boolean available = AppLauncher.isAvailable(app);
            kind.getStyleClass().removeAll("chip-success", "chip-danger");
            if (available) {
                kind.setText(app.targetType() == AppEntry.TargetType.EXECUTABLE ? "Ready to launch" : "Installed app");
                kind.getStyleClass().add("chip-success");
                launch.setDisable(false);
            } else {
                kind.setText("Not installed on this PC");
                kind.getStyleClass().add("chip-danger");
                launch.setDisable(true);
            }
            setGraphic(box);
        }
    }

    private void startScreenSharePolling() {
        if (screenSharePoller != null) {
            return;
        }
        screenSharePoller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "screenshare-poller");
            t.setDaemon(true);
            return t;
        });
        screenSharePoller.scheduleWithFixedDelay(this::checkScreenShareSession, 1, 2, TimeUnit.SECONDS);
    }

    private void stopScreenSharePolling() {
        if (screenSharePoller != null) {
            screenSharePoller.shutdownNow();
            screenSharePoller = null;
        }
        closeScreenShareClient();
    }

    private void checkScreenShareSession() {
        try {
            ScreenShareSession session = ScreenShareSessionStore.find(room.id());
            if (session != null && session.isValid()) {
                if (currentShareSession == null || !currentShareSession.equals(session)) {
                    currentShareSession = session;
                    Platform.runLater(() -> connectToScreenShare(session));
                }
            } else {
                if (currentShareSession != null) {
                    currentShareSession = null;
                    Platform.runLater(this::closeScreenShareClient);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void connectToScreenShare(ScreenShareSession session) {
        closeScreenShareClient();
        currentShareSession = session;
        screenShareWindow = new ScreenShareWindow();
        screenShareWindow.show();

        screenShareClient = new ScreenShareClient(
                session.hostAddress(),
                session.port(),
                frameBytes -> {
                    if (screenShareWindow != null) {
                        screenShareWindow.updateFrame(frameBytes);
                    }
                },
                () -> Platform.runLater(this::closeScreenShareClient)
        );
        screenShareClient.start();
    }

    private void closeScreenShareClient() {
        currentShareSession = null;
        if (screenShareClient != null) {
            screenShareClient.stop();
            screenShareClient = null;
        }
        if (screenShareWindow != null) {
            screenShareWindow.close();
            screenShareWindow = null;
        }
    }

    public boolean canExit() {
        return exitAllowed;
    }
}
