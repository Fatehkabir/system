package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.apps.AppLauncher;
import com.examworkspace.model.*;
import com.examworkspace.room.RoomService;
import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;

public class DashboardView extends BorderPane {

    private enum Filter {
        ALL("All"), LIVE("Live"), UPCOMING("Upcoming"), ENDED("Ended");

        final String label;

        Filter(String label) {
            this.label = label;
        }

        boolean matches(RoomStatus status) {
            return switch (this) {
                case ALL -> true;
                case LIVE -> status == RoomStatus.LIVE;
                case UPCOMING -> status == RoomStatus.UPCOMING;
                case ENDED -> status == RoomStatus.ENDED;
            };
        }
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a");

    private final ExamWorkspaceApp app;
    private final Teacher teacher;
    private final RoomService rooms;

    private final List<Room> loaded = new ArrayList<>();
    private final Map<Long, List<AppEntry>> apps = new HashMap<>();
    private final Map<Long, List<RoomMember>> members = new HashMap<>();
    private final Map<Long, Label> statusBadges = new HashMap<>();
    private final Map<Long, StackPane> statusDots = new HashMap<>();
    private final HBox livePillBox = new HBox(7);
    private final StackPane livePillDot = new StackPane();
    private final Label livePillLabel = new Label();
    private final Label panelStatus = new Label();
    private final FlowPane cards = new FlowPane(14, 14);
    private final VBox panelHost = new VBox();
    private final VBox roomNav = new VBox(3);
    private ScrollPane scroll;
    private ScheduledExecutorService memberRefresher;

    private Filter filter = Filter.ALL;
    private Long selectedId;
    private boolean passwordVisible;
    private PauseTransition boundary;

    public DashboardView(ExamWorkspaceApp app, Teacher teacher, RoomService rooms) {
        this.app = app;
        this.teacher = teacher;
        this.rooms = rooms;
        getStyleClass().add("dash-shell");

        setLeft(sidebar());
        setCenter(main());
        parentProperty().addListener((obs, previous, parent) -> {
            if (parent == null) {
                if (boundary != null) {
                    boundary.stop();
                }
                stopMemberRefresh();
            } else {
                startMemberRefresh();
            }
        });
        reload();
        startMemberRefresh();
    }

    private Node sidebar() {
        HBox brand = BrandMark.lockup(36, "TEACHER CONSOLE");
        Button exams = AppShell.navItem(Icons.DASHBOARD, "Exam Rooms", true);
        exams.setMouseTransparent(true);

        Label section = new Label("YOUR ROOMS");
        section.getStyleClass().add("side-section");

        ScrollPane roomScroll = new ScrollPane(roomNav);
        roomScroll.setFitToWidth(true);
        roomScroll.getStyleClass().addAll("edge-to-edge", "side-scroll");
        VBox.setVgrow(roomScroll, Priority.ALWAYS);

        Button themeToggle = Ui.themeToggleButton(false);

        Ui.Avatar avatar = new Ui.Avatar(34);
        avatar.setName(teacher.fullName());
        Label name = new Label(teacher.fullName());
        name.getStyleClass().add("user-name");
        Label role = new Label("@" + teacher.username());
        role.getStyleClass().add("user-handle");
        VBox identity = new VBox(1, name, role);
        identity.setMinWidth(0);
        HBox.setHgrow(identity, Priority.ALWAYS);

        Button signOut = Ui.iconButton(Icons.LOGOUT, "Sign out");
        signOut.getStyleClass().add("icon-button-on-dark");
        signOut.setOnAction(e -> app.showLogin());

        HBox userCard = new HBox(10, avatar, identity, signOut);
        userCard.setAlignment(Pos.CENTER_LEFT);
        userCard.getStyleClass().add("side-user");

        VBox footer = new VBox(8, themeToggle, userCard);
        footer.getStyleClass().add("side-footer");

        VBox side = new VBox(12, brand, exams, section, roomScroll, footer);
        side.getStyleClass().add("nav-rail");
        VBox.setVgrow(roomScroll, Priority.ALWAYS);
        return side;
    }

    private Node main() {
        Label kicker = new Label("DASHBOARD");
        kicker.getStyleClass().add("dash-kicker");
        Label title = new Label("Exam Rooms");
        title.getStyleClass().add("dash-title");

        Button serverBadge = new Button("Server: " + com.examworkspace.db.Database.getServerDisplayName(),
                Icons.of(Icons.SERVER, 13));
        serverBadge.getStyleClass().add("server-badge");
        serverBadge.setTooltip(new Tooltip("Click to view or change Server Connection"));
        Motion.press(serverBadge);
        serverBadge.setOnAction(e -> ServerConfigDialog.show(this, () -> {
            serverBadge.setText("Server: " + com.examworkspace.db.Database.getServerDisplayName());
            reload();
        }));

        livePillDot.getStyleClass().addAll("status-dot", "dot-live");
        livePillBox.setAlignment(Pos.CENTER_LEFT);
        livePillBox.getChildren().setAll(livePillDot, livePillLabel);
        livePillBox.getStyleClass().addAll("live-pill", "live-pill-idle");

        Button create = Ui.primaryButton("New Room", Icons.PLUS);
        create.setOnAction(e -> createRoom());

        FlowPane headerActions = new FlowPane(8, 8, serverBadge, livePillBox, create);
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
        scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("edge-to-edge");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox page = new VBox(16, header, filterTabs, scroll);
        page.getStyleClass().add("dash-main");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return page;
    }

    private void startMemberRefresh() {
        if (memberRefresher != null) {
            return;
        }
        memberRefresher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dashboard-member-refresher");
            t.setDaemon(true);
            return t;
        });
        memberRefresher.scheduleWithFixedDelay(() -> {
            Long currentSelected = selectedId;
            for (Room room : List.copyOf(loaded)) {
                if (currentSelected != null && room.id() != currentSelected && room.statusAt(Instant.now()) != RoomStatus.LIVE) {
                    continue;
                }
                try {
                    List<RoomMember> fresh = rooms.listMembers(room);
                    List<RoomMember> previous = members.get(room.id());
                    if (!fresh.equals(previous)) {
                        members.put(room.id(), fresh);
                        if (currentSelected != null && currentSelected == room.id()) {
                            Platform.runLater(() -> renderPanel(Instant.now()));
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }, 3, 3, TimeUnit.SECONDS);
    }

    private void stopMemberRefresh() {
        if (memberRefresher != null) {
            memberRefresher.shutdownNow();
            memberRefresher = null;
        }
    }

    private void reload() {
        try {
            loaded.clear();
            loaded.addAll(rooms.listRooms());
            apps.clear();
            apps.putAll(rooms.appsByRoom());
            members.clear();
            for (Room room : loaded) {
                members.put(room.id(), rooms.listMembers(room));
            }
        } catch (RuntimeException ex) {
            System.err.println("[DashboardView] Failed to reload rooms: " + ex.getMessage());
        }
        if (selectedId != null && loaded.stream().noneMatch(room -> room.id() == selectedId)) {
            selectedId = null;
        }
        if (selectedId == null && !loaded.isEmpty()) {
            Instant now = Instant.now();
            selectedId = loaded.stream()
                    .filter(room -> room.statusAt(now) == RoomStatus.LIVE)
                    .findFirst()
                    .or(() -> loaded.stream().filter(room -> room.statusAt(now) == RoomStatus.UPCOMING).findFirst())
                    .orElse(loaded.getFirst())
                    .id();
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
            Label empty = new Label("No rooms yet");
            empty.getStyleClass().add("side-empty");
            roomNav.getChildren().add(empty);
            return;
        }
        for (Room room : loaded) {
            StackPane dot = new StackPane();
            dot.getStyleClass().add("status-dot");
            styleDot(dot, room.statusAt(now));
            statusDots.put(room.id(), dot);

            Label name = new Label(room.name());
            name.getStyleClass().add("side-room-name");
            name.setMaxWidth(150);
            Region spacer = Ui.spacer();
            Label count = new Label(Integer.toString(room.appCount()));
            count.getStyleClass().add("side-count");
            HBox row = new HBox(8, dot, name, spacer, count);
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
            cards.getChildren().add(Ui.emptyState(Icons.ROOM, "No rooms yet",
                    "Create a room, give it a schedule, and choose the apps allowed during the exam.",
                    newRoomButton()));
            panelHost.getChildren().clear();
            panelHost.getStyleClass().clear();
            return;
        }
        List<Room> visible = loaded.stream().filter(room -> filter.matches(room.statusAt(now))).toList();
        if (visible.isEmpty()) {
            cards.getChildren().add(Ui.emptyState(Icons.SEARCH, "Nothing in this filter",
                    "No rooms are " + filter.label.toLowerCase(Locale.ROOT) + " right now."));
        } else {
            List<Node> cardNodes = new ArrayList<>(visible.size());
            for (Room room : visible) {
                cardNodes.add(card(room, now));
            }
            cards.getChildren().setAll(cardNodes);
            if (animateCards) {
                Motion.staggerEntrance(cardNodes);
            }
        }
        renderPanel(now);
    }

    private Button newRoomButton() {
        Button create = Ui.primaryButton("New Room", Icons.PLUS);
        create.setOnAction(e -> createRoom());
        return create;
    }

    private Node card(Room room, Instant now) {
        Label badge = new Label();
        badge.getStyleClass().add("status-pill");
        styleStatus(badge, room.statusAt(now));
        statusBadges.put(room.id(), badge);

        int joined = members.getOrDefault(room.id(), List.of()).size();
        Label count = new Label((room.appCount() == 1 ? "1 app" : room.appCount() + " apps")
                + "  \u00b7  " + (joined == 1 ? "1 live" : joined + " live"));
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
        chip.setOnMouseClicked(e -> {
            e.consume();
            launchApp(appEntry);
        });
        return chip;
    }

    private void renderPanel(Instant now) {
        panelHost.getChildren().clear();
        Room room = selected();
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

        Label subtitle = new Label("Manage permitted software, access credentials, and live proctoring for this room.");
        subtitle.getStyleClass().add("panel-subtitle");
        subtitle.setWrapText(true);

        Button workspace = Ui.primaryButton("Open Workspace", Icons.MONITOR);
        workspace.setOnAction(e -> app.showRoom(teacher, rooms, room));

        Button add = new Button("Add apps", Icons.of(Icons.PLUS, 14));
        add.getStyleClass().addAll("quiet", "sm");
        Motion.press(add);
        add.setOnAction(e -> addInstalled(room));

        Button browse = new Button("Browse .exe", Icons.of(Icons.FOLDER, 14));
        browse.getStyleClass().addAll("quiet", "sm");
        Motion.press(browse);
        browse.setOnAction(e -> browseExe(room));

        Button editSchedule = new Button("Edit schedule", Icons.of(Icons.CALENDAR, 14));
        editSchedule.getStyleClass().addAll("quiet", "sm");
        Motion.press(editSchedule);
        editSchedule.setOnAction(e -> editSchedule(room));

        Button changePassword = new Button("Change password", Icons.of(Icons.LOCK, 14));
        changePassword.getStyleClass().addAll("quiet", "sm");
        Motion.press(changePassword);
        changePassword.setOnAction(e -> changePassword(room));

        Button delete = new Button("Delete room", Icons.of(Icons.TRASH, 14));
        delete.getStyleClass().addAll("danger", "sm");
        Motion.press(delete);
        delete.setOnAction(e -> deleteRoom(room));

        FlowPane actionBar = new FlowPane(8, 8, add, browse, editSchedule, changePassword, delete);
        actionBar.setAlignment(Pos.CENTER_LEFT);

        HBox head = new HBox(12, new VBox(4, titleRow, subtitle), Ui.spacer(), workspace);
        head.setAlignment(Pos.CENTER_LEFT);

        VBox headerBlock = new VBox(10, head, actionBar);
        headerBlock.getStyleClass().add("panel-header-bar");

        Label appsHeading = new Label("PERMITTED APPLICATIONS");
        appsHeading.getStyleClass().add("section-heading");

        VBox inspectorBody = new VBox(16, headerBlock, credentials(room),
                membersSection(room), new VBox(8, appsHeading, appWrap(room)));
        panelHost.getChildren().setAll(inspectorBody);
        panelHost.getStyleClass().setAll("exam-panel");
    }

    private Node membersSection(Room room) {
        List<RoomMember> roster = members.getOrDefault(room.id(), List.of());
        Label title = new Label("LIVE STUDENTS");
        title.getStyleClass().add("section-heading");
        Label subtitle = new Label(roster.isEmpty()
                ? "No students are currently connected to this room."
                : roster.size() == 1 ? "1 student currently active" : roster.size() + " students currently active");
        subtitle.getStyleClass().add("panel-subtitle");

        VBox block = new VBox(8, new VBox(2, title, subtitle));
        if (roster.isEmpty()) {
            return block;
        }

        FlowPane flow = new FlowPane(8, 8);
        for (RoomMember member : roster) {
            flow.getChildren().add(memberChip(member));
        }
        block.getChildren().add(flow);
        return block;
    }

    private Node memberChip(RoomMember member) {
        StackPane presence = new StackPane();
        presence.getStyleClass().addAll("status-dot", "dot-live");
        Motion.pulse(presence);
        Label name = new Label(member.displayName());
        name.getStyleClass().add("app-chip-name");
        Label roll = new Label(member.rollNumber());
        roll.getStyleClass().add("app-chip-kind");
        Label kind = new Label("Live");
        kind.getStyleClass().addAll("chip", "chip-success");
        VBox text = new VBox(1, name, roll);
        HBox chip = new HBox(8, presence, text, kind);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("app-chip");
        return chip;
    }

    private Node credentials(Room room) {
        Label idCaption = new Label("ROOM ID");
        idCaption.getStyleClass().add("cred-caption");
        Label idValue = new Label(room.roomCode());
        idValue.getStyleClass().add("cred-value");
        Button copyId = Ui.iconButton(Icons.COPY, "Copy room ID");
        copyId.getStyleClass().add("icon-button-on-dark");
        copyId.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(room.roomCode());
            Clipboard.getSystemClipboard().setContent(content);
            Ui.toast(this, "Room ID copied to clipboard", true);
        });
        HBox idRow = new HBox(8, new VBox(2, idCaption, idValue), Ui.spacer(), copyId);
        idRow.setAlignment(Pos.CENTER_LEFT);
        idRow.getStyleClass().add("cred-box");

        Label passCaption = new Label("ROOM PASSWORD");
        passCaption.getStyleClass().add("cred-caption");
        boolean hasPassword = room.roomPassword() != null && !room.roomPassword().isBlank();
        Label passValue = new Label();
        passValue.getStyleClass().add("cred-value");
        Button reveal = Ui.iconButton(Icons.EYE, "Show password");
        reveal.getStyleClass().add("icon-button-on-dark");

        Button copyPass = Ui.iconButton(Icons.COPY, "Copy password");
        copyPass.getStyleClass().add("icon-button-on-dark");
        copyPass.setVisible(hasPassword);
        copyPass.setManaged(hasPassword);
        copyPass.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(room.roomPassword());
            Clipboard.getSystemClipboard().setContent(content);
            Ui.toast(this, "Room password copied to clipboard", true);
        });

        Runnable applyRevealState = () -> {
            if (!hasPassword) {
                passValue.setText("\u2014");
                reveal.setVisible(false);
                reveal.setManaged(false);
                return;
            }
            if (passwordVisible) {
                passValue.setText(room.roomPassword());
                reveal.setGraphic(Icons.of(Icons.EYE_OFF, 16));
                reveal.setTooltip(new Tooltip("Hide password"));
            } else {
                passValue.setText("\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022");
                reveal.setGraphic(Icons.of(Icons.EYE, 16));
                reveal.setTooltip(new Tooltip("Show password"));
            }
        };
        applyRevealState.run();
        reveal.setOnAction(e -> {
            passwordVisible = !passwordVisible;
            applyRevealState.run();
        });

        HBox passRow = new HBox(6, new VBox(2, passCaption, passValue), Ui.spacer(), reveal, copyPass);
        passRow.setAlignment(Pos.CENTER_LEFT);
        passRow.getStyleClass().add("cred-box");
        HBox.setHgrow(idRow, Priority.ALWAYS);
        HBox.setHgrow(passRow, Priority.ALWAYS);

        Label note = new Label("Only visible to your teacher account. Share these credentials with students when the exam begins.");
        note.getStyleClass().add("cred-note");
        return new VBox(8, new HBox(12, idRow, passRow), note);
    }

    private Node appWrap(Room room) {
        FlowPane flow = new FlowPane(10, 10);
        for (AppEntry appEntry : apps.getOrDefault(room.id(), List.of())) {
            flow.getChildren().add(appChip(room, appEntry));
        }
        Button addTile = new Button("Add app", Icons.of(Icons.PLUS, 14));
        addTile.getStyleClass().add("add-tile");
        Motion.press(addTile);
        addTile.setOnAction(e -> addInstalled(room));
        flow.getChildren().add(addTile);
        return flow;
    }

    private Node appChip(Room room, AppEntry appEntry) {
        Label name = new Label(appEntry.name());
        name.getStyleClass().add("app-chip-name");
        name.setMaxWidth(150);
        Label kind = new Label(appEntry.targetType() == AppEntry.TargetType.EXECUTABLE ? "Program file" : "Installed app");
        kind.getStyleClass().add("app-chip-kind");
        Button launch = Ui.iconButton(Icons.PLAY, "Launch " + appEntry.name());
        launch.getStyleClass().add("icon-button-on-dark");
        launch.setOnAction(e -> launchApp(appEntry));
        Button remove = new Button("\u00d7");
        remove.getStyleClass().add("chip-remove");
        remove.setTooltip(new Tooltip("Remove " + appEntry.name()));
        remove.setOnAction(e -> removeApp(room, appEntry));
        AppGlyph glyph = new AppGlyph(30);
        glyph.setApp(appEntry);
        HBox chip = new HBox(8, glyph, new VBox(1, name, kind), launch, remove);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("app-chip");
        chip.setOnMouseClicked(e -> {
            if (!Ui.isWithin(e.getTarget(), remove) && !Ui.isWithin(e.getTarget(), launch)) {
                launchApp(appEntry);
            }
        });
        return chip;
    }

    private void select(long id) {
        if (selectedId != null && selectedId == id) {
            return;
        }
        selectedId = id;
        passwordVisible = false;
        render(false);
    }

    private Room selected() {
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
        for (Room room : loaded) {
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
        boundary = new PauseTransition(Duration.millis(Math.max(wait, 400)));
        boundary.setOnFinished(e -> refreshStatuses());
        boundary.play();
    }

    private void refreshStatuses() {
        Instant now = Instant.now();
        boolean filterChanged = false;
        for (Room room : loaded) {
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
        Room room = selected();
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

    private void createRoom() {
        Room created = RoomDialogs.create(this, rooms);
        if (created == null) {
            return;
        }
        selectedId = created.id();
        passwordVisible = true;
        reload();
        Ui.toast(this, "Room " + created.roomCode() + " created", true);
    }

    private void editSchedule(Room room) {
        RoomDialogs.Schedule draft = RoomDialogs.schedule(this, room.startsAt(), room.endsAt());
        if (draft == null) {
            return;
        }
        try {
            rooms.updateSchedule(room, draft.start(), draft.end());
            reload();
            Ui.toast(this, "Schedule updated", true);
        } catch (RoomService.RoomException ex) {
            Ui.showError(this, "Could not update the schedule", ex.getMessage());
        } catch (RuntimeException ex) {
            Ui.showError(this, "Could not update the schedule", ex);
        }
    }

    private void changePassword(Room room) {
        String password = RoomDialogs.password(this);
        if (password == null) {
            return;
        }
        try {
            rooms.changePassword(room, password);
            passwordVisible = true;
            reload();
            Ui.toast(this, "Room password updated", true);
        } catch (RoomService.RoomException ex) {
            Ui.showError(this, "Could not change the password", ex.getMessage());
        } catch (RuntimeException ex) {
            Ui.showError(this, "Could not change the password", ex);
        }
    }

    private void deleteRoom(Room room) {
        if (!Ui.confirmDestructive(this, "Delete \"" + room.name() + "\"?",
                "The room, its ID, and its app list will be removed. Installed apps stay on this PC.",
                "Delete room")) {
            return;
        }
        try {
            rooms.deleteRoom(room);
            if (selectedId != null && selectedId == room.id()) {
                selectedId = null;
            }
            reload();
            Ui.toast(this, "Room deleted", true);
        } catch (RuntimeException ex) {
            Ui.showError(this, "Could not delete room", ex);
        }
    }

    private void addInstalled(Room room) {
        java.util.Set<String> existing = apps.getOrDefault(room.id(), List.of()).stream()
                .map(entry -> entry.launchTarget().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet());
        AppPickerDialog dialog = new AppPickerDialog(existing);
        dialog.initOwner(Ui.windowOf(this));
        dialog.showAndWait().filter(chosen -> !chosen.isEmpty()).ifPresent(chosen -> addApps(room, chosen));
    }

    private void browseExe(Room room) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Choose a program");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Programs (*.exe)", "*.exe"));
        List<File> files = chooser.showOpenMultipleDialog(Ui.windowOf(this));
        if (files == null || files.isEmpty()) {
            return;
        }
        addApps(room, files.stream()
                .map(file -> AppEntry.unsaved(file.getName().replaceFirst("(?i)\\.exe$", ""),
                        file.getAbsolutePath(), AppEntry.TargetType.EXECUTABLE))
                .toList());
    }

    private void addApps(Room room, List<AppEntry> chosen) {
        try {
            int added = rooms.addApps(room, chosen);
            reload();
            Ui.toast(this, added == 0 ? "Those apps are already in this room"
                    : added == 1 ? "1 app added" : added + " apps added", added > 0);
        } catch (RuntimeException ex) {
            Ui.showError(this, "Could not add apps", ex);
        }
    }

    private void launchApp(AppEntry appEntry) {
        try {
            AppLauncher.launch(appEntry);
            Ui.toast(this, "Starting " + appEntry.name(), true);
        } catch (IOException ex) {
            Ui.showError(this, "Could not launch " + appEntry.name(), ex);
        }
    }

    private void removeApp(Room room, AppEntry appEntry) {
        try {
            rooms.removeApps(room, List.of(appEntry));
            reload();
            Ui.toast(this, appEntry.name() + " removed", true);
        } catch (RuntimeException ex) {
            Ui.showError(this, "Could not remove the app", ex);
        }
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

    private static String formatSchedule(Room room) {
        var start = room.startsAt().atZone(ZoneId.systemDefault());
        var end = room.endsAt().atZone(ZoneId.systemDefault());
        if (start.toLocalDate().equals(end.toLocalDate())) {
            return DAY.format(start) + "  \u00b7  " + CLOCK.format(start) + " \u2013 " + CLOCK.format(end);
        }
        return DAY.format(start) + " " + CLOCK.format(start) + "  \u2013  " + DAY.format(end) + " "
                + CLOCK.format(end);
    }
}
