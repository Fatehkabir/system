package com.examworkspace.screenshare;

import com.examworkspace.AppInfo;
import com.examworkspace.ui.Motion;
import com.examworkspace.ui.Theme;
import java.io.ByteArrayInputStream;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * A floating, always-on-top JavaFX window that displays the teacher's live screen.
 * Preserves always-on-top, free move/resize, and close blocking while active.
 */
public final class ScreenShareWindow {

    private static final double INIT_WIDTH  = 800;
    private static final double INIT_HEIGHT = 480;

    private final Stage stage;
    private final ImageView imageView;
    private final Label statusLabel;
    private volatile boolean receivedFirstFrame = false;

    public ScreenShareWindow() {
        stage = new Stage(StageStyle.DECORATED);
        stage.setTitle(AppInfo.NAME + " \u2014 Teacher's Screen (Live)");
        stage.setAlwaysOnTop(true);
        stage.setWidth(INIT_WIDTH);
        stage.setHeight(INIT_HEIGHT);
        stage.setMinWidth(400);
        stage.setMinHeight(260);

        imageView = new ImageView();
        imageView.setPreserveRatio(true);
        imageView.setSmooth(true);
        imageView.fitWidthProperty().bind(stage.widthProperty().subtract(16));
        imageView.fitHeightProperty().bind(stage.heightProperty().subtract(54));

        StackPane liveDot = new StackPane();
        liveDot.getStyleClass().add("status-dot");
        liveDot.setStyle("-fx-background-color: #ef4444;");
        Motion.pulse(liveDot);

        Label liveText = new Label("LIVE BROADCAST");
        HBox liveBadge = new HBox(6, liveDot, liveText);
        liveBadge.setAlignment(Pos.CENTER_LEFT);
        liveBadge.getStyleClass().add("broadcast-live-badge");

        Label hintText = new Label("Always on top  \u00b7  Resizable");
        hintText.getStyleClass().add("cell-subtitle");

        HBox topBar = new HBox(12, liveBadge, hintText);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("broadcast-bar");

        statusLabel = new Label("Connecting to teacher's screen\u2026");
        statusLabel.getStyleClass().add("panel-subtitle");

        StackPane contentStack = new StackPane(imageView, statusLabel);
        StackPane.setAlignment(statusLabel, Pos.CENTER);
        VBox.setVgrow(contentStack, Priority.ALWAYS);

        VBox root = new VBox(topBar, contentStack);
        root.getStyleClass().add("broadcast-root");

        Scene scene = new Scene(root, INIT_WIDTH, INIT_HEIGHT);
        Theme.styleWindow(stage, scene);
        stage.setScene(scene);

        // Prevent the student from closing the window manually while sharing
        stage.setOnCloseRequest(e -> e.consume());
    }

    /** Shows the window. Call on the JavaFX Application Thread. */
    public void show() {
        stage.show();
        stage.toFront();
    }

    /** Renders a new JPEG frame. Safe to call from any thread. */
    public void updateFrame(byte[] jpegBytes) {
        Image img = new Image(new ByteArrayInputStream(jpegBytes));
        Platform.runLater(() -> {
            imageView.setImage(img);
            if (!receivedFirstFrame) {
                receivedFirstFrame = true;
                statusLabel.setVisible(false);
                statusLabel.setManaged(false);
            }
        });
    }

    /** Closes the window gracefully (called when the teacher stops sharing). */
    public void close() {
        Platform.runLater(stage::close);
    }
}
