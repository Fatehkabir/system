package com.examworkspace.ui;

import com.examworkspace.db.Database;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.DialogPane;
import javafx.stage.Stage;

/**
 * Manages Keystone's Dual Theme system (Refined Dark Fluent default + Clean Windows 11 Light)
 * across all open JavaFX scenes, dialogs, secondary stages, and native Windows DWM title bars.
 */
public final class Theme {

    private static final String LIGHT_CLASS = "theme-light";

    private static final String STYLESHEET = Objects
            .requireNonNull(Theme.class.getResource("/com/examworkspace/app.css"), "app.css is missing")
            .toExternalForm();

    private static final BooleanProperty DARK_MODE = new SimpleBooleanProperty(loadSavedDarkMode());
    private static final List<WeakReference<Scene>> TRACKED_SCENES = new CopyOnWriteArrayList<>();
    private static final List<WeakReference<DialogPane>> TRACKED_DIALOGS = new CopyOnWriteArrayList<>();

    static {
        DARK_MODE.addListener((obs, wasDark, isDark) -> {
            saveDarkMode(isDark);
            syncTrackedSurfaces(isDark);
            WindowsWindowStyler.syncAllOpenWindows(isDark);
        });
    }

    private Theme() {
    }

    public static boolean isDark() {
        return DARK_MODE.get();
    }

    public static BooleanProperty darkModeProperty() {
        return DARK_MODE;
    }

    public static void setDark(boolean dark) {
        DARK_MODE.set(dark);
    }

    public static void toggle() {
        setDark(!isDark());
    }

    public static void applyTo(Scene scene) {
        if (scene == null) {
            return;
        }
        if (!scene.getStylesheets().contains(STYLESHEET)) {
            scene.getStylesheets().add(STYLESHEET);
        }
        applyThemeClass(scene.getRoot(), isDark());
        scene.rootProperty().addListener((obs, oldRoot, newRoot) -> applyThemeClass(newRoot, isDark()));
        trackScene(scene);
        if (scene.getWindow() != null) {
            WindowsWindowStyler.attach(scene.getWindow());
        } else {
            scene.windowProperty().addListener((obs, oldWin, newWin) -> {
                if (newWin != null) {
                    WindowsWindowStyler.attach(newWin);
                }
            });
        }
    }

    /** Convenience helper for secondary popup Stages (Website policy, Submission preview, Evidence, Screen share). */
    public static void styleWindow(Stage stage, Scene scene) {
        if (scene != null) {
            applyTo(scene);
        }
        if (stage != null) {
            WindowsWindowStyler.attach(stage);
        }
    }

    /** Dialogs live in their own scene, so they need the stylesheet and window styler applied separately. */
    public static void applyTo(DialogPane pane) {
        if (pane == null) {
            return;
        }
        if (!pane.getStylesheets().contains(STYLESHEET)) {
            pane.getStylesheets().add(STYLESHEET);
        }
        if (!pane.getStyleClass().contains("app-dialog")) {
            pane.getStyleClass().add("app-dialog");
        }
        applyThemeClass(pane, isDark());
        trackDialog(pane);
        pane.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene != null) {
                applyTo(newScene);
            }
        });
        if (pane.getScene() != null) {
            applyTo(pane.getScene());
        }
    }

    private static void applyThemeClass(Parent node, boolean dark) {
        if (node == null) {
            return;
        }
        if (dark) {
            node.getStyleClass().remove(LIGHT_CLASS);
        } else if (!node.getStyleClass().contains(LIGHT_CLASS)) {
            node.getStyleClass().add(LIGHT_CLASS);
        }
    }

    private static void trackScene(Scene scene) {
        TRACKED_SCENES.removeIf(ref -> ref.get() == null || ref.get() == scene);
        TRACKED_SCENES.add(new WeakReference<>(scene));
    }

    private static void trackDialog(DialogPane pane) {
        TRACKED_DIALOGS.removeIf(ref -> ref.get() == null || ref.get() == pane);
        TRACKED_DIALOGS.add(new WeakReference<>(pane));
    }

    private static void syncTrackedSurfaces(boolean dark) {
        for (Iterator<WeakReference<Scene>> it = TRACKED_SCENES.iterator(); it.hasNext(); ) {
            Scene s = it.next().get();
            if (s == null) {
                TRACKED_SCENES.removeIf(ref -> ref.get() == null);
            } else {
                applyThemeClass(s.getRoot(), dark);
            }
        }
        for (Iterator<WeakReference<DialogPane>> it = TRACKED_DIALOGS.iterator(); it.hasNext(); ) {
            DialogPane p = it.next().get();
            if (p == null) {
                TRACKED_DIALOGS.removeIf(ref -> ref.get() == null);
            } else {
                applyThemeClass(p, dark);
            }
        }
    }

    private static Path prefFile() {
        return Database.dataDir().resolve("ui-theme.txt");
    }

    private static boolean loadSavedDarkMode() {
        try {
            Path file = prefFile();
            if (Files.isRegularFile(file)) {
                String val = Files.readString(file, StandardCharsets.UTF_8).trim();
                if ("light".equalsIgnoreCase(val)) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        return true; // Refined Dark Fluent default
    }

    private static void saveDarkMode(boolean dark) {
        try {
            Path file = prefFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, dark ? "dark" : "light", StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
