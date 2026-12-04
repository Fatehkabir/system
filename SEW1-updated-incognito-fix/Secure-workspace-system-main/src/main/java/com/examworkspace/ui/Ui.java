package com.examworkspace.ui;

import com.examworkspace.room.RoomService;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.event.EventTarget;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.TextAlignment;
import javafx.stage.Window;
import javafx.util.Duration;

public final class Ui {

    private Ui() {
    }

    /** Runs {@code work} off the JavaFX thread and delivers the result (or error) back on it. */
    static <T> void runAsync(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onError) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(e -> onSuccess.accept(task.getValue()));
        task.setOnFailed(e -> onError.accept(task.getException()));
        Thread thread = new Thread(task, "exam-workspace-worker");
        thread.setDaemon(true);
        thread.start();
    }

    static Region spacer() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return spacer;
    }

    static Button iconButton(String svgPath, String tooltip) {
        Button button = new Button();
        button.setGraphic(Icons.of(svgPath, 16));
        button.getStyleClass().add("icon-button");
        button.setTooltip(new Tooltip(tooltip));
        button.setFocusTraversable(false);
        Motion.press(button);
        return button;
    }

    static Button primaryButton(String text, String svgPath) {
        Button button = new Button(text, Icons.of(svgPath, 15, "icon-on-accent"));
        button.getStyleClass().add("primary");
        Motion.press(button);
        return button;
    }

    /** Reusable Dark / Light theme toggle button (compact for auth corner, full-width for sidebar footer). */
    static Button themeToggleButton(boolean compact) {
        Button button = new Button();
        button.setFocusTraversable(false);
        button.getStyleClass().add(compact ? "theme-toggle-compact" : "theme-toggle");
        if (!compact) {
            button.setMaxWidth(Double.MAX_VALUE);
            button.setAlignment(Pos.CENTER_LEFT);
        }
        Runnable sync = () -> {
            boolean dark = Theme.isDark();
            Region icon = Icons.of(dark ? Icons.SUN : Icons.MOON, 15);
            if (compact) {
                button.setText(dark ? "Light" : "Dark");
                button.setGraphic(icon);
                button.setTooltip(new Tooltip(dark ? "Switch to Clean Windows 11 Light theme" : "Switch to Refined Dark Fluent theme"));
            } else {
                Label mode = new Label(dark ? "Light Theme" : "Dark Theme");
                mode.getStyleClass().add("theme-toggle-label");
                Label pill = new Label(dark ? "Dark" : "Light");
                pill.getStyleClass().add("theme-toggle-pill");
                HBox row = new HBox(9, icon, mode, spacer(), pill);
                row.setAlignment(Pos.CENTER_LEFT);
                button.setText(null);
                button.setGraphic(row);
                button.setTooltip(new Tooltip("Toggle Dark / Light appearance"));
            }
        };
        sync.run();
        Theme.darkModeProperty().addListener((obs, o, n) -> sync.run());
        button.setOnAction(e -> Theme.toggle());
        Motion.press(button);
        return button;
    }

    static VBox field(String label, Node control) {
        Label caption = new Label(label);
        caption.getStyleClass().add("field-label");
        return new VBox(6, caption, control);
    }

    static TextField searchField(String prompt) {
        TextField field = new TextField();
        field.setPromptText(prompt);
        field.getStyleClass().add("search-field");
        field.setPrefWidth(240);
        return field;
    }

    static HBox banner(Label message) {
        message.setWrapText(true);
        HBox banner = new HBox(9, Icons.of(Icons.WARNING, 16, "icon-danger"), message);
        banner.setAlignment(Pos.CENTER_LEFT);
        banner.getStyleClass().addAll("banner", "banner-danger");
        banner.managedProperty().bind(banner.visibleProperty());
        banner.setVisible(false);
        return banner;
    }

    static void showBanner(HBox banner, Label message, String text) {
        message.setText(text);
        boolean wasVisible = banner.isVisible();
        banner.setVisible(true);
        if (!wasVisible) {
            Motion.reveal(banner);
        }
        Motion.shake(banner);
    }

    static VBox emptyState(String svgPath, String title, String message, Node... actions) {
        StackPane tile = new StackPane(Icons.of(svgPath, 26, "icon-empty"));
        tile.getStyleClass().add("empty-icon");

        Label heading = new Label(title);
        heading.getStyleClass().add("empty-title");

        Label body = new Label(message);
        body.getStyleClass().add("empty-message");
        body.setWrapText(true);
        body.setMaxWidth(420);
        body.setTextAlignment(TextAlignment.CENTER);

        VBox box = new VBox(10, tile, heading, body);
        box.setAlignment(Pos.CENTER);
        box.getStyleClass().add("empty-state");
        if (actions.length > 0) {
            HBox row = new HBox(8, actions);
            row.setAlignment(Pos.CENTER);
            box.getChildren().add(row);
        }
        return box;
    }

    static boolean isWithin(EventTarget target, Node ancestor) {
        Node node = target instanceof Node n ? n : null;
        while (node != null) {
            if (node == ancestor) {
                return true;
            }
            node = node.getParent();
        }
        return false;
    }

    public static void toast(Node owner, String message, boolean success) {
        if (owner == null) {
            return;
        }
        Scene scene = owner.getScene();
        if (scene == null || scene.getRoot() == null) {
            return;
        }
        if (!(scene.getRoot().lookup(".toast-layer") instanceof Pane layer)) {
            return;
        }

        Label text = new Label(message);
        text.setWrapText(true);
        text.setMaxWidth(360);
        HBox toast = new HBox(10,
                Icons.of(success ? Icons.CHECK : Icons.WARNING, 17, success ? "icon-toast-ok" : "icon-toast-bad"),
                text);
        toast.setAlignment(Pos.CENTER_LEFT);
        toast.getStyleClass().addAll("toast", success ? "toast-success" : "toast-danger");
        toast.setOpacity(0);
        toast.setTranslateY(12);
        toast.setScaleX(0.97);
        toast.setScaleY(0.97);
        layer.getChildren().add(toast);

        FadeTransition fadeIn = new FadeTransition(Duration.millis(180), toast);
        fadeIn.setToValue(1);
        fadeIn.setInterpolator(Motion.FLUENT_OUT);

        TranslateTransition slideIn = new TranslateTransition(Duration.millis(200), toast);
        slideIn.setToY(0);
        slideIn.setInterpolator(Motion.FLUENT_OUT);

        ScaleTransition scaleIn = new ScaleTransition(Duration.millis(200), toast);
        scaleIn.setToX(1.0);
        scaleIn.setToY(1.0);
        scaleIn.setInterpolator(Motion.FLUENT_OUT);

        FadeTransition fadeOut = new FadeTransition(Duration.millis(220), toast);
        fadeOut.setToValue(0);
        TranslateTransition slideOut = new TranslateTransition(Duration.millis(220), toast);
        slideOut.setToY(6);

        SequentialTransition animation = new SequentialTransition(
                new ParallelTransition(fadeIn, slideIn, scaleIn),
                new PauseTransition(Duration.seconds(3.0)),
                new ParallelTransition(fadeOut, slideOut));
        animation.setOnFinished(e -> layer.getChildren().remove(toast));
        animation.play();
    }

    static void showError(Node owner, String title, Throwable error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        if (error.getCause() != null && error.getCause().getMessage() != null) {
            message += "\n\n" + error.getCause().getMessage();
        }
        showError(owner, title, message);
    }

    static void showError(Node owner, String title, String message) {
        Dialog<ButtonType> dialog = messageDialog(owner, Icons.WARNING, true, title, message);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        Button close = (Button) dialog.getDialogPane().lookupButton(ButtonType.CLOSE);
        close.getStyleClass().add("primary");
        Motion.press(close);
        dialog.showAndWait();
    }

    static boolean confirmDestructive(Node owner, String title, String message, String confirmText) {
        Dialog<ButtonType> dialog = messageDialog(owner, Icons.TRASH, true, title, message);
        ButtonType confirm = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, confirm);
        Button btn = (Button) dialog.getDialogPane().lookupButton(confirm);
        btn.getStyleClass().add("danger-solid");
        Motion.press(btn);
        return dialog.showAndWait().filter(confirm::equals).isPresent();
    }

    /** Clean themed non-destructive confirmation dialog (replaces raw Modena Alerts). */
    static boolean confirmAction(Node owner, String svgPath, String title, String message, String confirmText) {
        Dialog<ButtonType> dialog = messageDialog(owner, svgPath, false, title, message);
        ButtonType confirm = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, confirm);
        Button btn = (Button) dialog.getDialogPane().lookupButton(confirm);
        btn.getStyleClass().add("primary");
        Motion.press(btn);
        return dialog.showAndWait().filter(confirm::equals).isPresent();
    }

    static <T> T confirm(Node owner, String title, String confirmText, String message, VBox fields,
                         RoomDialogs.Attempt<T> read) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(windowOf(owner));
        dialog.setTitle(title);
        dialog.setResizable(false);

        DialogPane pane = dialog.getDialogPane();
        Theme.applyTo(pane);
        pane.setHeaderText(null);

        Label heading = new Label(title);
        heading.getStyleClass().add("dialog-title");
        Label body = new Label(message);
        body.getStyleClass().add("dialog-message");
        body.setWrapText(true);
        body.setMaxWidth(400);
        body.setMinHeight(Region.USE_PREF_SIZE);

        VBox content = new VBox(16, new VBox(6, heading, body), fields);
        content.getStyleClass().add("dialog-content");
        pane.setContent(content);

        ButtonType confirm = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(ButtonType.CANCEL, confirm);
        Button confirmButton = (Button) pane.lookupButton(confirm);
        confirmButton.getStyleClass().add("primary");
        Motion.press(confirmButton);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isPresent() && result.get() == confirm) {
            try {
                return read.run();
            } catch (RoomService.RoomException ex) {
                showError(owner, title, ex.getMessage());
                return null;
            }
        }
        return null;
    }

    static Optional<String> promptName(Node owner, String title, String message, String initial,
                                       String prompt, String confirmText) {
        Dialog<String> dialog = new Dialog<>();
        dialog.initOwner(windowOf(owner));
        dialog.setTitle(title);
        dialog.setResizable(false);

        DialogPane pane = dialog.getDialogPane();
        Theme.applyTo(pane);
        pane.setHeaderText(null);

        Label heading = new Label(title);
        heading.getStyleClass().add("dialog-title");
        Label body = new Label(message);
        body.getStyleClass().add("dialog-message");
        body.setWrapText(true);
        body.setMaxWidth(380);
        body.setMinHeight(Region.USE_PREF_SIZE);

        TextField input = new TextField(initial);
        input.setPromptText(prompt);
        input.setPrefWidth(380);

        VBox content = new VBox(16, new VBox(6, heading, body), field("Room name", input));
        content.getStyleClass().add("dialog-content");
        pane.setContent(content);

        ButtonType confirm = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().addAll(ButtonType.CANCEL, confirm);
        Button confirmButton = (Button) pane.lookupButton(confirm);
        confirmButton.getStyleClass().add("primary");
        Motion.press(confirmButton);
        confirmButton.disableProperty().bind(
                Bindings.createBooleanBinding(() -> input.getText().strip().isEmpty(), input.textProperty()));

        dialog.setResultConverter(button -> button == confirm ? input.getText() : null);
        Platform.runLater(input::requestFocus);
        return dialog.showAndWait();
    }

    private static Dialog<ButtonType> messageDialog(Node owner, String svgPath, boolean danger,
                                                    String title, String message) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(windowOf(owner));
        dialog.setTitle(title);
        dialog.setResizable(false);

        DialogPane pane = dialog.getDialogPane();
        Theme.applyTo(pane);
        pane.setHeaderText(null);

        StackPane tile = new StackPane(Icons.of(svgPath, 19, danger ? "icon-danger" : "icon-accent"));
        tile.getStyleClass().addAll("dialog-icon", danger ? "dialog-icon-danger" : "dialog-icon-accent");

        Label heading = new Label(title);
        heading.getStyleClass().add("dialog-title");
        heading.setWrapText(true);
        Label body = new Label(message);
        body.getStyleClass().add("dialog-message");
        body.setWrapText(true);
        body.setMinHeight(Region.USE_PREF_SIZE);

        VBox text = new VBox(6, heading, body);
        text.setMaxWidth(360);
        VBox content = new VBox(14, tile, text);
        content.getStyleClass().add("dialog-content");
        pane.setContent(content);
        return dialog;
    }

    static Window windowOf(Node node) {
        return node == null || node.getScene() == null ? null : node.getScene().getWindow();
    }

    /** Theme-aware initials avatar badge that adapts contrast between Dark Fluent and Light modes. */
    static final class Avatar extends StackPane {

        private final Label label = new Label();
        private String currentName = "";

        Avatar(double size) {
            label.getStyleClass().add("avatar-text");
            label.setStyle("-fx-font-size: " + Math.round(size * 0.36) + "px;");
            getChildren().add(label);
            getStyleClass().add("avatar");
            setMinSize(size, size);
            setPrefSize(size, size);
            setMaxSize(size, size);
            Theme.darkModeProperty().addListener((obs, o, n) -> applyPalette());
        }

        void setName(String name) {
            currentName = name == null ? "" : name.strip();
            label.setText(initials(currentName));
            applyPalette();
        }

        private void applyPalette() {
            int hue = Math.abs(currentName.toLowerCase(Locale.ROOT).hashCode() % 360);
            if (Theme.isDark()) {
                setStyle("-fx-background-color: hsba(" + hue + ", 62%, 52%, 0.24); "
                        + "-fx-border-color: hsba(" + hue + ", 72%, 68%, 0.42); "
                        + "-fx-border-radius: 8; -fx-background-radius: 8;");
                label.setTextFill(Color.hsb(hue, 0.35, 0.96));
            } else {
                setStyle("-fx-background-color: hsba(" + hue + ", 68%, 50%, 0.14); "
                        + "-fx-border-color: hsba(" + hue + ", 62%, 48%, 0.28); "
                        + "-fx-border-radius: 8; -fx-background-radius: 8;");
                label.setTextFill(Color.hsb(hue, 0.72, 0.42));
            }
        }

        private static String initials(String name) {
            String[] words = name.split("[\\s._-]+");
            StringBuilder initials = new StringBuilder();
            for (String word : words) {
                if (!word.isBlank() && initials.length() < 2) {
                    initials.append(Character.toUpperCase(word.charAt(0)));
                }
            }
            return initials.isEmpty() ? "?" : initials.toString();
        }
    }
}
