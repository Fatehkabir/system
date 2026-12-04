package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.model.AppEntry;
import com.examworkspace.model.JoinableRoom;
import com.examworkspace.model.RoomStatus;
import com.examworkspace.model.Student;
import com.examworkspace.room.StudentRoomService;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

public class StudentDashboardView extends BorderPane {

    private enum Filter {
        ALL("All"), LIVE("Live"), UPCOMING("Upcoming");

        final String label;

        Filter(String label) {
            this.label = label;
        }

        boolean matches(RoomStatus status) {
            return switch (this) {
                case ALL -> status == RoomStatus.LIVE || status == RoomStatus.UPCOMING;
                case LIVE -> status == RoomStatus.LIVE;
                case UPCOMING -> status == RoomStatus.UPCOMING;
            };
        }
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a");

    private final ExamWorkspaceApp app;
    private final Student student;
    private final StudentRoomService rooms;

    private final List<JoinableRoom> loaded = new ArrayList<>();
    private final Map<Long, List<AppEntry>> apps = new HashMap<>();
    private final Map<Long, Label> statusBadges = new HashMap<>();
    private final Map<Long, StackPane> statusDots = new HashMap<>();
    private final HBox livePillBox = new HBox(7);
    private final StackPane livePillDot = new StackPane();
    private final Label livePillLabel = new Label();
    private final Label panelStatus = new Label();
    private final FlowPane cards = new FlowPane(14, 14);
    private final VBox panelHost = new VBox();
    private final VBox roomNav = new VBox(3);

    private Filter filter = Filter.ALL;
    private Long selectedId;
    private PauseTransition boundary;

    public StudentDashboardView(ExamWorkspaceApp app, Student student) {
        this.app = app;
        this.student = student;
        this.rooms = new StudentRoomService();
        getStyleClass().add("dash-shell");

        setLeft(sidebar());
        setCenter(main());
        parentProperty().addListener((obs, previous, parent) -> {
            if (parent == null && boundary != null) {
                boundary.stop();
            }
        });
        reload();
    }

    private Node sidebar() {
        HBox brand = BrandMark.lockup(36, "STUDENT PORTAL");
        Button available = AppShell.navItem(Icons.DASHBOARD, "Available rooms", true);
        available.setMouseTransparent(true);

        Label section = new Label("ROOMS");
        section.getStyleClass().add("side-section");

        ScrollPane roomScroll = new ScrollPane(roomNav);
        roomScroll.setFitToWidth(true);
        roomScroll.getStyleClass().addAll("edge-to-edge", "side-scroll");
        VBox.setVgrow(roomScroll, Priority.ALWAYS);

        Button themeToggle = Ui.themeToggleButton(false);

        String displayName = (student != null && !student.fullName().isBlank()) ? student.fullName() : "Guest";
        String handleText = (student != null && !student.username().isBlank()) ? "@" + student.username() : "Guest session";
        Ui.Avatar avatar = new Ui.Avatar(34);
        avatar.setName(displayName);
        Label name = new Label(displayName);
        name.getStyleClass().add("user-name");
        Label role = new Label(handleText);
        role.getStyleClass().add("user-handle");
        VBox identity = new VBox(1, name, role);
        identity.setMinWidth(0);
        HBox.setHgrow(identity, Priority.ALWAYS);

        Button signOut = Ui.iconButton(Icons.LOGOUT, "Sign out");
        signOut.getStyleClass().add("icon-button-on-dark");
        signOut.setOnAction(e -> {
            com.examworkspace.submission.SubmissionService.cleanupAllLocalWorkspaces();
            app.showStudentEntry();
        });

        HBox userCard = new HBox(10, avatar, identity, signOut);
        userCard.setAlignment(Pos.CENTER_LEFT);
        userCard.getStyleClass().add("side-user");

        VBox footer = new VBox(8, themeToggle, userCard);
        footer.getStyleClass().add("side-footer");

        VBox side = new VBox(12, brand, available, section, roomScroll, footer);
        side.getStyleClass().add("nav-rail");
        VBox.setVgrow(roomScroll, Priority.ALWAYS);
        return side;
    }

    private Node main() {
        Label kicker = new Label("STUDENT PORTAL");
        kicker.getStyleClass().add("dash-kicker");
        Label title = new Label("Available rooms");
        title.getStyleClass().add("dash-title");

        Button serverBadge = new Button("Server: " + com.examworkspace.db.Database.getServerDisplayName(),
                Icons.of(Icons.SERVER, 13));
        serverBadge.getStyleClass().add("server-badge");
        serverBadge.setTooltip(new Tooltip("Click to change Server / Connect to Teacher PC"));
        Motion.press(serverBadge);
        serverBadge.setOnAction(e -> ServerConfigDialog.show(this, () -> {
            serverBadge.setText("Server: " + com.examworkspace.db.Database.getServerDisplayName());
            reload();
        }));

        Region refreshIcon = Icons.of(Icons.REFRESH, 14);
        Button refreshBtn = new Button("Refresh", refreshIcon);
        refreshBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(refreshBtn);
        refreshBtn.setOnAction(e -> {
            Motion.spinOnce(refreshIcon);
            reload();
        });

        livePillDot.getStyleClass().addAll("status-dot", "dot-live");
        livePillBox.setAlignment(Pos.CENTER_LEFT);
        livePillBox.getChildren().setAll(livePillDot, livePillLabel);
        livePillBox.getStyleClass().addAll("live-pill", "live-pill-idle");

        FlowPane headerActions = new FlowPane(8, 8, serverBadge, refreshBtn, livePillBox);
        headerActions.setAlignment(Pos.CENTER_RIGHT);

        HBox header = new HBox(12, new VBox(2, kicker, title), Ui.spacer(), headerActions);
        header.setAlignment(Pos.CENTER_LEFT);

        SegmentedTabs filterTabs = new SegmentedTabs();
        for (Filter option : Filter.values()) {
            filterTabs.addTab(option.name(), option.label, null);
        }
        filterTabs.setOnSelect((idx, dir) -> {
            filter = Filter.values()[idx];
            renderBoard(true);
        });

        cards.getStyleClass().add("exam-grid");
        VBox content = new VBox(18, cards, panelHost);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("edge-to-edge");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox page = new VBox(16, header, filterTabs, scroll);
        page.getStyleClass().add("dash-main");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return page;
    }

    private void reload() {
        try {
            loaded.clear();
            loaded.addAll(rooms.listAvailableRooms());
            apps.clear();
            apps.putAll(rooms.appsByRoom());
        } catch (RuntimeException ex) {
            System.err.println("[StudentDashboardView] Failed to reload rooms: " + ex.getMessage());
            return;
        }
        if (selectedId != null && loaded.stream().noneMatch(room -> room.id() == selectedId)) {
            selectedId = null;
        }
        if (selectedId == null && !loaded.isEmpty()) {
            selectedId = loaded.getFirst().id();
        }
        render(true);
        armBoundary();
    }

    private void render(boolean animateCards) {
        renderNav();
        renderBoard(animateCards);
        updateLivePill();
    }

    private void renderNav() {
        roomNav.getChildren().clear();
        statusDots.clear();
        Instant now = Instant.now();
        if (loaded.isEmpty()) {
            Label empty = new Label("No active rooms");
            empty.getStyleClass().add("side-empty");
            roomNav.getChildren().add(empty);
            return;
        }
        for (JoinableRoom room : loaded) {
            StackPane dot = new StackPane();
            styleDot(dot, room.statusAt(now));
            statusDots.put(room.id(), dot);
            Label label = new Label(room.name());
            label.getStyleClass().add("side-room-name");
            label.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(label, Priority.ALWAYS);
            HBox row = new HBox(8, dot, label);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("side-room");
            if (selectedId != null && room.id() == selectedId) {
                row.getStyleClass().add("side-room-active");
            }
            row.setOnMouseClicked(e -> select(room.id()));
            roomNav.getChildren().add(row);
        }
    }

    private void renderBoard(boolean animateCards) {
        cards.getChildren().clear();
        statusBadges.clear();
        Instant now = Instant.now();
        if (loaded.isEmpty()) {
            Button connectServerBtn = Ui.primaryButton("Connect to Teacher PC", Icons.WIFI);
            connectServerBtn.setOnAction(e -> ServerConfigDialog.show(this, this::reload));

            cards.getChildren().add(Ui.emptyState(Icons.ROOM, "No rooms available",
                    "If your teacher created a room on another PC, click below to connect to the Teacher PC over Wi-Fi.",
                    connectServerBtn));
            panelHost.getChildren().clear();
            panelHost.getStyleClass().clear();
            return;
        }
        List<JoinableRoom> visible = loaded.stream().filter(room -> filter.matches(room.statusAt(now))).toList();
        if (visible.isEmpty()) {
            cards.getChildren().add(Ui.emptyState(Icons.SEARCH, "Nothing in this filter",
                    "No rooms are " + filter.label.toLowerCase(Locale.ROOT) + " right now."));
        } else {
            List<Node> cardNodes = new ArrayList<>(visible.size());
            for (JoinableRoom room : visible) {
                cardNodes.add(card(room, now));
            }
            cards.getChildren().setAll(cardNodes);
            if (animateCards) {
                Motion.staggerEntrance(cardNodes);
            }
        }
        renderPanel(now);
    }

    private Node card(JoinableRoom room, Instant now) {
        Label badge = new Label();
        badge.getStyleClass().add("status-pill");
        styleStatus(badge, room.statusAt(now));
        statusBadges.put(room.id(), badge);

        Label count = new Label(room.appCount() == 1 ? "1 app" : room.appCount() + " apps");
        count.getStyleClass().add("card-meta");
        HBox top = new HBox(8, badge, Ui.spacer(), count);
        top.setAlignment(Pos.CENTER_LEFT);

        Label name = new Label(room.name());
        name.getStyleClass().add("exam-card-name");
        Label code = new Label(room.roomCode());
        code.getStyleClass().add("exam-card-code");

        HBox whenRow = new HBox(6, Icons.of(Icons.CALENDAR, 12), new Label(formatSchedule(room)));
        whenRow.setAlignment(Pos.CENTER_LEFT);
        ((Label) whenRow.getChildren().get(1)).getStyleClass().add("exam-card-when");

        FlowPane chips = new FlowPane(6, 6);
        List<AppEntry> roomApps = apps.getOrDefault(room.id(), List.of());
        roomApps.stream().limit(3).forEach(entry -> chips.getChildren().add(miniChip(entry)));
        if (roomApps.size() > 3) {
            Label more = new Label("+" + (roomApps.size() - 3));
            more.getStyleClass().add("mini-more");
            chips.getChildren().add(more);
        }

        VBox card = new VBox(8, top, new VBox(2, name, code), whenRow, chips);
        card.getStyleClass().add("exam-card");
        if (selectedId != null && room.id() == selectedId) {
            card.getStyleClass().add("exam-card-selected");
        }
        card.setPrefWidth(278);
        Motion.cardHover(card);
        card.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                select(room.id());
            }
        });
        return card;
    }

    private Node miniChip(AppEntry appEntry) {
        Label name = new Label(appEntry.name());
        name.getStyleClass().add("mini-chip-name");
        name.setMaxWidth(110);
        AppGlyph glyph = new AppGlyph(18);
        glyph.setApp(appEntry);
        HBox chip = new HBox(6, glyph, name);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("mini-chip");
        return chip;
    }

    private void renderPanel(Instant now) {
        panelHost.getChildren().clear();
        JoinableRoom room = selected();
        if (room == null) {
            return;
        }
        Label title = new Label(room.name());
        title.getStyleClass().add("panel-title");

        panelStatus.setText(room.statusAt(now).label() + "  \u00b7  " + formatSchedule(room));
        panelStatus.getStyleClass().setAll("panel-status",
                "status-" + room.statusAt(now).name().toLowerCase(Locale.ROOT));

        HBox titleRow = new HBox(10, title, panelStatus);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        Label subtitle = new Label("Room ID " + room.roomCode() + "  \u00b7  "
                + (room.appCount() == 1 ? "1 app allowed" : room.appCount() + " apps allowed"));
        subtitle.getStyleClass().add("panel-subtitle");

        Button join = Ui.primaryButton("Join room", Icons.LOCK);
        join.setOnAction(e -> joinRoom(room));

        HBox head = new HBox(12, new VBox(4, titleRow, subtitle), Ui.spacer(), join);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("panel-header-bar");

        Label note = new Label("Ask your teacher for the room password, then join to enter the secure exam workspace.");
        note.getStyleClass().add("cred-note");
        note.setWrapText(true);

        Label appsHeading = new Label("PERMITTED APPLICATIONS");
        appsHeading.getStyleClass().add("section-heading");

        FlowPane flow = new FlowPane(10, 10);
        for (AppEntry appEntry : apps.getOrDefault(room.id(), List.of())) {
            flow.getChildren().add(previewChip(appEntry));
        }
        if (flow.getChildren().isEmpty()) {
            Label empty = new Label("No apps have been added to this room yet.");
            empty.getStyleClass().add("panel-subtitle");
            flow.getChildren().add(empty);
        }

        panelHost.getChildren().setAll(new VBox(14, head, note, new VBox(8, appsHeading, flow)));
        panelHost.getStyleClass().setAll("exam-panel");
    }

    private Node previewChip(AppEntry appEntry) {
        Label name = new Label(appEntry.name());
        name.getStyleClass().add("app-chip-name");
        name.setMaxWidth(150);
        Label kind = new Label(appEntry.targetType() == AppEntry.TargetType.EXECUTABLE
                ? "Program file" : "Installed app");
        kind.getStyleClass().add("app-chip-kind");
        AppGlyph glyph = new AppGlyph(30);
        glyph.setApp(appEntry);
        HBox chip = new HBox(8, glyph, new VBox(1, name, kind));
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("app-chip");
        return chip;
    }

    private void joinRoom(JoinableRoom room) {
        StudentJoinDialog.JoinResult result = StudentJoinDialog.ask(this, rooms, room, student);
        if (result == null) {
            return;
        }
        Ui.toast(this, "Joined " + result.room().name(), true);
        app.showStudentRoom(result.room(), result.student());
    }

    private void select(long id) {
        if (selectedId != null && selectedId == id) {
            return;
        }
        selectedId = id;
        render(false);
    }

    private JoinableRoom selected() {
        if (selectedId == null) {
            return null;
        }
        return loaded.stream().filter(room -> room.id() == selectedId).findFirst().orElse(null);
    }

    private void updateLivePill() {
        long live = loaded.stream().filter(room -> room.statusAt(Instant.now()) == RoomStatus.LIVE).count();
        livePillLabel.setText(live == 1 ? "1 room live" : live + " rooms live");
        livePillBox.getStyleClass().setAll("live-pill", live == 0 ? "live-pill-idle" : "live-pill-on");
        livePillDot.setVisible(live > 0);
        livePillDot.setManaged(live > 0);
        if (live > 0) {
            Motion.pulse(livePillDot);
        } else {
            Motion.stopPulse(livePillDot);
        }
    }

    private void armBoundary() {
        if (boundary != null) {
            boundary.stop();
        }
        Instant now = Instant.now();
        Instant next = null;
        for (JoinableRoom room : loaded) {
            for (Instant moment : List.of(room.startsAt(), room.endsAt())) {
                if (moment.isAfter(now) && (next == null || moment.isBefore(next))) {
                    next = moment;
                }
            }
        }
        if (next == null) {
            return;
        }
        long wait = Math.min(java.time.Duration.between(now, next).toMillis() + 400, 30_000);
        boundary = new PauseTransition(javafx.util.Duration.millis(Math.max(wait, 400)));
        boundary.setOnFinished(e -> refreshStatuses());
        boundary.play();
    }

    private void refreshStatuses() {
        Instant now = Instant.now();
        boolean needsReload = loaded.stream().anyMatch(room -> room.statusAt(now) == RoomStatus.ENDED);
        if (needsReload) {
            reload();
            return;
        }
        boolean filterChanged = false;
        for (JoinableRoom room : loaded) {
            RoomStatus status = room.statusAt(now);
            Label badge = statusBadges.get(room.id());
            if (badge != null && !badge.getText().equals(status.label())) {
                if (filter != Filter.ALL) {
                    filterChanged = true;
                }
                styleStatus(badge, status);
            }
            StackPane dot = statusDots.get(room.id());
            if (dot != null) {
                styleDot(dot, status);
            }
        }
        updateLivePill();
        JoinableRoom room = selected();
        if (room != null) {
            panelStatus.setText(room.statusAt(now).label() + "  \u00b7  " + formatSchedule(room));
            panelStatus.getStyleClass().setAll("panel-status",
                    "status-" + room.statusAt(now).name().toLowerCase(Locale.ROOT));
        }
        if (filterChanged) {
            renderBoard(false);
        }
        armBoundary();
    }

    private static void styleStatus(Label badge, RoomStatus status) {
        badge.setText(status.label());
        badge.getStyleClass().removeAll("status-live", "status-upcoming", "status-ended");
        if (!badge.getStyleClass().contains("status-pill")) {
            badge.getStyleClass().add("status-pill");
        }
        badge.getStyleClass().add("status-" + status.name().toLowerCase(Locale.ROOT));
    }

    private static void styleDot(StackPane dot, RoomStatus status) {
        dot.getStyleClass().removeAll("dot-live", "dot-upcoming", "dot-ended");
        if (!dot.getStyleClass().contains("status-dot")) {
            dot.getStyleClass().add("status-dot");
        }
        dot.getStyleClass().add("dot-" + status.name().toLowerCase(Locale.ROOT));
        if (status == RoomStatus.LIVE) {
            Motion.pulse(dot);
        } else {
            Motion.stopPulse(dot);
        }
    }

    private static String formatSchedule(JoinableRoom room) {
        var start = room.startsAt().atZone(ZoneId.systemDefault());
        var end = room.endsAt().atZone(ZoneId.systemDefault());
        if (start.toLocalDate().equals(end.toLocalDate())) {
            return DAY.format(start) + "  \u00b7  " + CLOCK.format(start) + " \u2013 " + CLOCK.format(end);
        }
        return DAY.format(start) + " " + CLOCK.format(start) + "  \u2013  " + DAY.format(end) + " "
                + CLOCK.format(end);
    }
}
