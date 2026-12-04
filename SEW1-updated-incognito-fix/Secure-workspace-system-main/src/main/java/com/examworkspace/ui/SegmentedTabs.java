package com.examworkspace.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * Reusable Windows 11 Fluent segmented tab bar with an animated sliding pill indicator,
 * optional vector icons, and live dynamic badge pills per tab.
 */
public final class SegmentedTabs extends StackPane {

    private static final class TabSlot {
        final String id;
        final Button button;
        final Label badge;

        TabSlot(String id, Button button, Label badge) {
            this.id = id;
            this.button = button;
            this.badge = badge;
        }
    }

    private final Pane thumbLayer = new Pane();
    private final Region thumb = new Region();
    private final HBox buttonRow = new HBox(2);
    private final List<TabSlot> slots = new ArrayList<>();
    private int selectedIndex = -1;
    private Timeline thumbAnim;
    private BiConsumer<Integer, Integer> onSelect; // (newIndex, direction)

    public SegmentedTabs() {
        getStyleClass().add("segmented-tabs");
        setAlignment(Pos.CENTER_LEFT);
        setMaxWidth(Region.USE_PREF_SIZE);

        thumb.getStyleClass().add("segmented-thumb");
        thumb.setManaged(false);
        thumb.setMouseTransparent(true);

        thumbLayer.setMouseTransparent(true);
        thumbLayer.getChildren().add(thumb);

        buttonRow.setAlignment(Pos.CENTER_LEFT);
        buttonRow.getStyleClass().add("segmented-row");

        getChildren().addAll(thumbLayer, buttonRow);

        widthProperty().addListener((obs, o, n) -> Platform.runLater(() -> snapThumb(false)));
        sceneProperty().addListener((obs, o, s) -> {
            if (s != null) {
                Platform.runLater(() -> snapThumb(false));
            }
        });
    }

    public int addTab(String id, String label, String iconSvgPath) {
        int index = slots.size();

        HBox content = new HBox(7);
        content.setAlignment(Pos.CENTER);
        if (iconSvgPath != null && !iconSvgPath.isBlank()) {
            content.getChildren().add(Icons.of(iconSvgPath, 14, "segmented-icon"));
        }
        Label text = new Label(label);
        text.getStyleClass().add("segmented-label");
        content.getChildren().add(text);

        Label badge = new Label();
        badge.getStyleClass().add("segmented-badge");
        badge.setVisible(false);
        badge.setManaged(false);
        content.getChildren().add(badge);

        Button btn = new Button();
        btn.setGraphic(content);
        btn.getStyleClass().add("segmented-btn");
        btn.setFocusTraversable(false);
        btn.setOnAction(e -> select(index, true));
        btn.boundsInParentProperty().addListener((obs, o, b) -> {
            if (selectedIndex == index) {
                snapThumb(false);
            }
        });

        TabSlot slot = new TabSlot(id, btn, badge);
        slots.add(slot);
        buttonRow.getChildren().add(btn);

        if (selectedIndex == -1) {
            select(0, false);
        }
        return index;
    }

    public void setOnSelect(BiConsumer<Integer, Integer> listener) {
        this.onSelect = listener;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public String getSelectedId() {
        return (selectedIndex >= 0 && selectedIndex < slots.size()) ? slots.get(selectedIndex).id : null;
    }

    public void select(int index, boolean notify) {
        if (index < 0 || index >= slots.size()) {
            return;
        }
        int previous = selectedIndex;
        if (index == previous) {
            return;
        }
        selectedIndex = index;
        for (int i = 0; i < slots.size(); i++) {
            Button btn = slots.get(i).button;
            if (i == index) {
                if (!btn.getStyleClass().contains("segmented-btn-active")) {
                    btn.getStyleClass().add("segmented-btn-active");
                }
            } else {
                btn.getStyleClass().remove("segmented-btn-active");
            }
        }
        snapThumb(previous >= 0);
        if (notify && onSelect != null) {
            int direction = previous < 0 ? 0 : (index > previous ? 1 : -1);
            onSelect.accept(index, direction);
        }
    }

    public void setBadge(int index, String text, boolean alertStyle) {
        if (index < 0 || index >= slots.size()) {
            return;
        }
        Label badge = slots.get(index).badge;
        boolean show = text != null && !text.isBlank();
        badge.setText(show ? text : "");
        badge.setVisible(show);
        badge.setManaged(show);
        badge.getStyleClass().remove("segmented-badge-alert");
        if (show && alertStyle) {
            badge.getStyleClass().add("segmented-badge-alert");
        }
        Platform.runLater(() -> snapThumb(false));
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (selectedIndex >= 0 && selectedIndex < slots.size()
                && (thumbAnim == null || thumbAnim.getStatus() != javafx.animation.Animation.Status.RUNNING)) {
            snapThumb(false);
        }
    }

    private void snapThumb(boolean animate) {
        if (selectedIndex < 0 || selectedIndex >= slots.size()) {
            return;
        }
        Button target = slots.get(selectedIndex).button;
        Bounds b = target.getBoundsInParent();
        if (b.getWidth() <= 0 || b.getHeight() <= 0) {
            return;
        }
        double x = b.getMinX();
        double y = b.getMinY();
        double w = b.getWidth();
        double h = b.getHeight();

        if (thumbAnim != null) {
            thumbAnim.stop();
        }
        if (!animate || thumb.getWidth() <= 0) {
            thumb.resizeRelocate(x, y, w, h);
            thumb.setTranslateX(0);
            thumb.setPrefSize(w, h);
            return;
        }

        double currentX = thumb.getLayoutX() + thumb.getTranslateX();
        double currentW = thumb.getWidth();
        thumb.setLayoutX(0);
        thumb.setLayoutY(y);
        thumb.setTranslateX(currentX);
        thumb.setPrefHeight(h);
        thumb.resize(currentW, h);

        thumbAnim = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(thumb.translateXProperty(), currentX),
                        new KeyValue(thumb.prefWidthProperty(), currentW)),
                new KeyFrame(Duration.millis(200),
                        new KeyValue(thumb.translateXProperty(), x, Motion.FLUENT_OUT),
                        new KeyValue(thumb.prefWidthProperty(), w, Motion.FLUENT_OUT))
        );
        thumbAnim.currentTimeProperty().addListener((obs, o, t) -> thumb.resize(thumb.getPrefWidth(), h));
        thumbAnim.setOnFinished(e -> {
            thumb.resizeRelocate(x, y, w, h);
            thumb.setTranslateX(0);
        });
        thumbAnim.play();
    }
}
