package com.examworkspace.ui;

import java.util.List;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.RotateTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.util.Duration;

/**
 * Conflict-free Windows 11 Fluent motion utilities.
 * Active transitions are tracked per node so rapid hover/click interactions never queue jitter.
 */
public final class Motion {

    public static final Interpolator FLUENT_OUT = Interpolator.SPLINE(0.16, 1.0, 0.3, 1.0);
    public static final Interpolator FLUENT_IN_OUT = Interpolator.SPLINE(0.4, 0.0, 0.2, 1.0);

    private static final String KEY_INTERACTION = "keystone.motion.interaction";
    private static final String KEY_SPIN = "keystone.motion.spin";
    private static final String KEY_PULSE = "keystone.motion.pulse";

    private Motion() {
    }

    /** Smooth page entrance (fade + subtle 8px upward glide). */
    public static void pageEnter(Node node) {
        if (node == null) {
            return;
        }
        node.setOpacity(0);
        node.setTranslateY(8);

        FadeTransition fade = new FadeTransition(Duration.millis(210), node);
        fade.setFromValue(0);
        fade.setToValue(1);
        fade.setInterpolator(FLUENT_OUT);

        TranslateTransition glide = new TranslateTransition(Duration.millis(230), node);
        glide.setFromY(8);
        glide.setToY(0);
        glide.setInterpolator(FLUENT_OUT);

        new ParallelTransition(fade, glide).play();
    }

    /** Directional horizontal slide + fade when switching tabs. */
    public static void tabSwitch(Node incoming, int direction) {
        if (incoming == null) {
            return;
        }
        double offset = direction == 0 ? 0 : (direction > 0 ? 14 : -14);
        incoming.setOpacity(0);
        incoming.setTranslateX(offset);

        FadeTransition fade = new FadeTransition(Duration.millis(180), incoming);
        fade.setFromValue(0);
        fade.setToValue(1);
        fade.setInterpolator(FLUENT_OUT);

        TranslateTransition slide = new TranslateTransition(Duration.millis(200), incoming);
        slide.setFromX(offset);
        slide.setToX(0);
        slide.setInterpolator(FLUENT_OUT);

        new ParallelTransition(fade, slide).play();
    }

    /** Subtle cascade entrance for room cards and metric tiles (capped to keep large sets snappy). */
    public static void staggerEntrance(List<? extends Node> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return;
        }
        int limit = Math.min(nodes.size(), 12);
        for (int i = 0; i < limit; i++) {
            Node n = nodes.get(i);
            n.setOpacity(0);
            n.setTranslateY(9);

            Duration delay = Duration.millis(i * 28.0);
            FadeTransition fade = new FadeTransition(Duration.millis(210), n);
            fade.setFromValue(0);
            fade.setToValue(1);
            fade.setInterpolator(FLUENT_OUT);

            TranslateTransition glide = new TranslateTransition(Duration.millis(230), n);
            glide.setFromY(9);
            glide.setToY(0);
            glide.setInterpolator(FLUENT_OUT);

            ParallelTransition pt = new ParallelTransition(fade, glide);
            pt.setDelay(delay);
            pt.play();
        }
    }

    /** Crisp modal/overlay entrance (gentle scale 0.96 -> 1.0 + fade). */
    public static void modalEnter(Node node) {
        if (node == null) {
            return;
        }
        node.setOpacity(0);
        node.setScaleX(0.96);
        node.setScaleY(0.96);
        node.setTranslateY(6);

        FadeTransition fade = new FadeTransition(Duration.millis(190), node);
        fade.setToValue(1);
        fade.setInterpolator(FLUENT_OUT);

        ScaleTransition scale = new ScaleTransition(Duration.millis(210), node);
        scale.setToX(1.0);
        scale.setToY(1.0);
        scale.setInterpolator(FLUENT_OUT);

        TranslateTransition move = new TranslateTransition(Duration.millis(210), node);
        move.setToY(0);
        move.setInterpolator(FLUENT_OUT);

        new ParallelTransition(fade, scale, move).play();
    }

    /** Smooth reveal for inline banners and selection action bars. */
    public static void reveal(Node node) {
        if (node == null) {
            return;
        }
        node.setOpacity(0);
        node.setTranslateY(-4);
        FadeTransition fade = new FadeTransition(Duration.millis(160), node);
        fade.setToValue(1);
        fade.setInterpolator(FLUENT_OUT);
        TranslateTransition slide = new TranslateTransition(Duration.millis(170), node);
        slide.setToY(0);
        slide.setInterpolator(FLUENT_OUT);
        new ParallelTransition(fade, slide).play();
    }

    /** Refined card hover elevation + subtle press feedback. */
    public static void lift(Node node) {
        cardHover(node);
    }

    public static void cardHover(Node node) {
        if (node == null) {
            return;
        }
        node.setOnMouseEntered(e -> animateCard(node, -2.5, 1.006));
        node.setOnMouseExited(e -> animateCard(node, 0.0, 1.0));
        node.setOnMousePressed(e -> animateCard(node, 0.0, 0.992));
        node.setOnMouseReleased(e -> animateCard(node, node.isHover() ? -2.5 : 0.0, node.isHover() ? 1.006 : 1.0));
    }

    /** Tactile button press/release micro-spring. */
    public static void press(Node node) {
        if (node == null) {
            return;
        }
        node.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> animateScale(node, 0.972, 90));
        node.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_RELEASED, e -> animateScale(node, 1.0, 130));
        node.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_EXITED, e -> {
            if (node.getScaleX() != 1.0) {
                animateScale(node, 1.0, 120);
            }
        });
    }

    /** Damped horizontal shake for validation / invalid credential / wrong unlock code errors. */
    public static void shake(Node node) {
        if (node == null) {
            return;
        }
        Timeline timeline = new Timeline(
                new KeyFrame(Duration.millis(0), new KeyValue(node.translateXProperty(), 0)),
                new KeyFrame(Duration.millis(55), new KeyValue(node.translateXProperty(), -7, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(115), new KeyValue(node.translateXProperty(), 7, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(175), new KeyValue(node.translateXProperty(), -5, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(235), new KeyValue(node.translateXProperty(), 4, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(290), new KeyValue(node.translateXProperty(), -2, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(330), new KeyValue(node.translateXProperty(), 0, FLUENT_OUT))
        );
        timeline.play();
    }

    /** Subtle continuous breathing pulse for live indicator dots (auto-stops when detached from scene). */
    public static void pulse(Node dot) {
        if (dot == null) {
            return;
        }
        stopStored(dot, KEY_PULSE);
        Timeline pulse = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(dot.opacityProperty(), 1.0),
                        new KeyValue(dot.scaleXProperty(), 1.0),
                        new KeyValue(dot.scaleYProperty(), 1.0)),
                new KeyFrame(Duration.millis(950),
                        new KeyValue(dot.opacityProperty(), 0.42, FLUENT_IN_OUT),
                        new KeyValue(dot.scaleXProperty(), 1.22, FLUENT_IN_OUT),
                        new KeyValue(dot.scaleYProperty(), 1.22, FLUENT_IN_OUT)),
                new KeyFrame(Duration.millis(1900),
                        new KeyValue(dot.opacityProperty(), 1.0, FLUENT_IN_OUT),
                        new KeyValue(dot.scaleXProperty(), 1.0, FLUENT_IN_OUT),
                        new KeyValue(dot.scaleYProperty(), 1.0, FLUENT_IN_OUT))
        );
        pulse.setCycleCount(Animation.INDEFINITE);
        dot.getProperties().put(KEY_PULSE, pulse);

        dot.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene == null) {
                pulse.stop();
            } else if (dot.isVisible()) {
                pulse.play();
            }
        });
        if (dot.getScene() != null) {
            pulse.play();
        }
    }

    public static void stopPulse(Node dot) {
        if (dot == null) {
            return;
        }
        stopStored(dot, KEY_PULSE);
        dot.setOpacity(1.0);
        dot.setScaleX(1.0);
        dot.setScaleY(1.0);
    }

    /** Starts or stops a smooth 360-degree spin on refresh/scan icons. */
    public static void setSpinning(Node icon, boolean spinning) {
        if (icon == null) {
            return;
        }
        if (!spinning) {
            stopStored(icon, KEY_SPIN);
            icon.setRotate(0);
            return;
        }
        if (icon.getProperties().get(KEY_SPIN) instanceof Animation existing
                && existing.getStatus() == Animation.Status.RUNNING) {
            return;
        }
        RotateTransition rt = new RotateTransition(Duration.millis(750), icon);
        rt.setByAngle(360);
        rt.setCycleCount(Animation.INDEFINITE);
        rt.setInterpolator(Interpolator.LINEAR);
        icon.getProperties().put(KEY_SPIN, rt);
        rt.play();
    }

    /** Single quick spin feedback (e.g., on manual Refresh click). */
    public static void spinOnce(Node icon) {
        if (icon == null) {
            return;
        }
        stopStored(icon, KEY_SPIN);
        RotateTransition rt = new RotateTransition(Duration.millis(420), icon);
        rt.setFromAngle(0);
        rt.setToAngle(360);
        rt.setInterpolator(FLUENT_OUT);
        icon.getProperties().put(KEY_SPIN, rt);
        rt.play();
    }

    private static void animateCard(Node node, double toY, double toScale) {
        stopStored(node, KEY_INTERACTION);
        Timeline t = new Timeline(new KeyFrame(Duration.millis(150),
                new KeyValue(node.translateYProperty(), toY, FLUENT_OUT),
                new KeyValue(node.scaleXProperty(), toScale, FLUENT_OUT),
                new KeyValue(node.scaleYProperty(), toScale, FLUENT_OUT)));
        node.getProperties().put(KEY_INTERACTION, t);
        t.play();
    }

    private static void animateScale(Node node, double to, double millis) {
        stopStored(node, KEY_INTERACTION);
        ScaleTransition st = new ScaleTransition(Duration.millis(millis), node);
        st.setToX(to);
        st.setToY(to);
        st.setInterpolator(FLUENT_OUT);
        node.getProperties().put(KEY_INTERACTION, st);
        st.play();
    }

    private static void stopStored(Node node, String key) {
        Object prev = node.getProperties().remove(key);
        if (prev instanceof Animation anim) {
            anim.stop();
        }
    }
}
