package com.examworkspace;

import com.examworkspace.db.Database;
import com.examworkspace.model.Room;
import com.examworkspace.model.Student;
import com.examworkspace.model.Teacher;
import com.examworkspace.room.RoomService;
import com.examworkspace.ui.BrandMark;
import com.examworkspace.ui.DashboardView;
import com.examworkspace.ui.LoginView;
import com.examworkspace.ui.Motion;
import com.examworkspace.ui.RegisterView;
import com.examworkspace.ui.RoomView;
import com.examworkspace.ui.StudentDashboardView;
import com.examworkspace.ui.StudentEntryView;
import com.examworkspace.ui.StudentLoginView;
import com.examworkspace.ui.StudentRegisterView;
import com.examworkspace.ui.StudentRoomView;
import com.examworkspace.ui.Theme;
import com.examworkspace.ui.Ui;
import com.examworkspace.ui.WindowsWindowStyler;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

public class ExamWorkspaceApp extends Application {

    /** Implemented by any screen that must record a student leaving when it stops being shown. */
    public interface Leavable {
        void leaveRoom();
    }

    private final StackPane content = new StackPane();
    private final VBox toastLayer = new VBox(8);
    private Parent currentView;
    private Stage primaryStage;

    @Override
    public void start(Stage stage) {
        // Covers the window being closed outright (the X button) while a student is in a room --
        // navigating to another screen is already handled by StudentRoomView's own scene listener.
        stage.setOnCloseRequest(e -> {
            if (currentView instanceof StudentRoomView studentRoom && !studentRoom.canExit()) {
                e.consume();
                Ui.toast(studentRoom, "The teacher has locked room exit until the exam is finished.", false);
                return;
            }
            com.examworkspace.net.LanDiscoveryService.stopBeacon();
            if (currentView instanceof Leavable leavable) {
                leavable.leaveRoom();
            }
            com.examworkspace.submission.SubmissionService.cleanupAllLocalWorkspaces();
        });

        toastLayer.getStyleClass().add("toast-layer");
        toastLayer.setAlignment(Pos.BOTTOM_RIGHT);
        toastLayer.setFillWidth(false);
        toastLayer.setMouseTransparent(true);
        toastLayer.setPickOnBounds(false);

        StackPane root = new StackPane(content, toastLayer);
        root.getStyleClass().add("app-canvas");
        Scene scene = new Scene(root, 1200, 760);
        Theme.applyTo(scene);

        stage.setTitle(AppInfo.WINDOW_TITLE);
        stage.setMinWidth(920);
        stage.setMinHeight(620);
        this.primaryStage = stage;
        WindowsWindowStyler.attach(stage);

        stage.fullScreenProperty().addListener((obs, wasFullScreen, isFullScreen) -> {
            if (!isFullScreen && currentView instanceof StudentRoomView studentRoom && !studentRoom.canExit()) {
                Platform.runLater(this::enterExamLockdown);
            }
        });
        stage.iconifiedProperty().addListener((obs, wasIconified, isIconified) -> {
            if (isIconified && currentView instanceof StudentRoomView studentRoom && !studentRoom.canExit()) {
                Platform.runLater(() -> {
                    stage.setIconified(false);
                    enterExamLockdown();
                });
            }
        });
        stage.setScene(scene);

        // Branded launch view while Database initializes off the FX thread
        content.getChildren().setAll(buildLaunchScreen());
        stage.show();

        long startedAt = System.currentTimeMillis();
        Thread initThread = new Thread(() -> {
            try {
                Database.initialize();
                com.examworkspace.monitor.OfflineViolationQueue.startWorker();
            } catch (Exception ex) {
                System.err.println("Database initial connection warning: " + ex.getMessage());
            }
            long elapsed = System.currentTimeMillis() - startedAt;
            long remaining = Math.max(0, 480 - elapsed);
            Platform.runLater(() -> {
                if (remaining == 0) {
                    showLogin();
                } else {
                    PauseTransition hold = new PauseTransition(Duration.millis(remaining));
                    hold.setOnFinished(e -> showLogin());
                    hold.play();
                }
            });
        }, "keystone-startup-init");
        initThread.setDaemon(true);
        initThread.start();
    }

    private Parent buildLaunchScreen() {
        Node emblem = BrandMark.tile(68);

        Label title = new Label(AppInfo.NAME);
        title.getStyleClass().add("launch-wordmark");

        Label tagline = new Label(AppInfo.TAGLINE.toUpperCase());
        tagline.getStyleClass().add("launch-tagline");

        Region fill = new Region();
        fill.getStyleClass().add("launch-bar-fill");
        fill.setMaxHeight(4);
        fill.setPrefHeight(4);
        fill.setPrefWidth(0);

        StackPane track = new StackPane(fill);
        track.setAlignment(Pos.CENTER_LEFT);
        track.getStyleClass().add("launch-bar-track");

        Label status = new Label("Initializing workspace\u2026");
        status.getStyleClass().add("launch-status");

        VBox center = new VBox(12, emblem, new VBox(2, title, tagline), track, status);
        ((VBox) center.getChildren().get(1)).setAlignment(Pos.CENTER);
        center.setAlignment(Pos.CENTER);

        StackPane launchRoot = new StackPane(center);
        launchRoot.getStyleClass().add("launch-root");

        Motion.modalEnter(center);
        Timeline barAnim = new Timeline(
                new KeyFrame(Duration.ZERO, new KeyValue(fill.prefWidthProperty(), 0)),
                new KeyFrame(Duration.millis(520), new KeyValue(fill.prefWidthProperty(), 180, Motion.FLUENT_OUT))
        );
        barAnim.play();
        return launchRoot;
    }

    public void showLogin() {
        setContent(new LoginView(this));
    }

    public void showRegister() {
        setContent(new RegisterView(this));
    }

    public void showDashboard(Teacher teacher) {
        setContent(new DashboardView(this, teacher, new RoomService(teacher)));
    }

    public void showRoom(Teacher teacher, RoomService rooms, Room room) {
        setContent(new RoomView(this, teacher, rooms, room));
    }

    public void showStudentEntry() {
        setContent(new StudentEntryView(this));
    }

    public void showStudentLogin() {
        setContent(new StudentLoginView(this));
    }

    public void showStudentRegister() {
        setContent(new StudentRegisterView(this));
    }

    public void showStudentDashboard(Student student) {
        setContent(new StudentDashboardView(this, student));
    }

    public void showStudentRoom(Room room, Student student) {
        setContent(new StudentRoomView(this, room, student));
    }

    public void enterExamLockdown() {
        if (primaryStage != null) {
            primaryStage.setFullScreenExitHint("");
            primaryStage.setFullScreenExitKeyCombination(javafx.scene.input.KeyCombination.NO_MATCH);
            primaryStage.setAlwaysOnTop(true);
            primaryStage.setFullScreen(true);
            com.examworkspace.ui.WindowsTaskbarHelper.hideTaskbar();
        }
        // Block the Windows key / Alt+Tab / system-switch input paths, defeat
        // touchpad gesture switching (Task View, virtual desktops), and keep the
        // exam window in front when a shell surface (Start, Task View, desktop)
        // grabs the foreground. All three layers are exam-lockdown-only and
        // fully released by exitExamLockdown().
        com.examworkspace.ui.SystemInputGuard.engage();
    }

    public void exitExamLockdown() {
        com.examworkspace.ui.SystemInputGuard.release();
        if (primaryStage != null) {
            primaryStage.setFullScreen(false);
            primaryStage.setAlwaysOnTop(false);
            com.examworkspace.ui.WindowsTaskbarHelper.showTaskbar();
        }
    }

    private void setContent(Parent view) {
        // Navigating away from a Leavable screen (e.g. the student's room) is itself a "leave" --
        // StudentRoomView's own scene listener already handles this; this covers the window
        // closing outright, when no navigation happens for that listener to react to.
        currentView = view;
        content.getChildren().setAll(view);
        Motion.pageEnter(view);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
