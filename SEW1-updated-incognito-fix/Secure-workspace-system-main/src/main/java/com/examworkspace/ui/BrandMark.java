package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import java.awt.BasicStroke;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.StrokeType;
import javax.imageio.ImageIO;

/**
 * Vector-rendered Keystone application mark and multi-DPI Windows icon generator.
 * Geometry mirrors the approved geometric trapezoid keystone arch identity.
 */
public final class BrandMark {

    private static List<Image> cachedWindowIcons;

    private BrandMark() {
    }

    /** Builds the crisp vector Keystone emblem at any display size. */
    public static Node tile(double size) {
        double scale = size / 64.0;
        double pad = 2.0 * scale;
        double inner = size - (pad * 2.0);
        double arc = 28.0 * scale; // rx = 14 on 64x64 grid

        Rectangle bg = new Rectangle(pad, pad, inner, inner);
        bg.setArcWidth(arc);
        bg.setArcHeight(arc);
        bg.setFill(new LinearGradient(0, 0, 1, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#172554")),
                new Stop(1.0, Color.web("#0b1120"))));
        bg.setStroke(Color.web("#60a5fa", 0.42));
        bg.setStrokeWidth(Math.max(1.0, 1.8 * scale));
        bg.setStrokeType(StrokeType.INSIDE);

        // Subtle top glass sheen
        Rectangle sheen = new Rectangle(pad + scale, pad + scale, Math.max(1, inner - 2 * scale), Math.max(1, inner * 0.48));
        sheen.setArcWidth(Math.max(2, arc - 2 * scale));
        sheen.setArcHeight(Math.max(2, arc - 2 * scale));
        sheen.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#ffffff", 0.14)),
                new Stop(1.0, Color.web("#ffffff", 0.0))));

        Polygon leftShoulder = scaledPolygon(scale,
                13.0, 22.0,
                21.0, 22.0,
                23.5, 44.0,
                16.0, 44.0);
        leftShoulder.setFill(Color.web("#3b82f6", 0.58));

        Polygon rightShoulder = scaledPolygon(scale,
                51.0, 22.0,
                43.0, 22.0,
                40.5, 44.0,
                48.0, 44.0);
        rightShoulder.setFill(Color.web("#3b82f6", 0.58));

        Polygon centerKeystone = scaledPolygon(scale,
                23.5, 15.0,
                40.5, 15.0,
                36.2, 49.0,
                27.8, 49.0);
        centerKeystone.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#f8fafc")),
                new Stop(1.0, Color.web("#bfdbfe"))));

        Pane canvas = new Pane(bg, sheen, leftShoulder, rightShoulder, centerKeystone);
        canvas.setMinSize(size, size);
        canvas.setPrefSize(size, size);
        canvas.setMaxSize(size, size);
        canvas.setMouseTransparent(true);

        StackPane wrapper = new StackPane(new Group(canvas));
        wrapper.setMinSize(size, size);
        wrapper.setPrefSize(size, size);
        wrapper.setMaxSize(size, size);
        wrapper.setMouseTransparent(true);
        return wrapper;
    }

    /** Horizontal brand lockup for sidebar headers and auth screens. */
    public static HBox lockup(double iconSize, String subtitleText) {
        Node mark = tile(iconSize);
        Label name = new Label(AppInfo.NAME);
        name.getStyleClass().add("brand-title");
        Label role = new Label(subtitleText);
        role.getStyleClass().add("brand-kicker");
        VBox text = new VBox(1, name, role);
        text.setAlignment(Pos.CENTER_LEFT);
        HBox row = new HBox(11, mark, text);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("brand");
        return row;
    }

    /**
     * Multi-resolution anti-aliased RGBA icons for Windows title bars, taskbar, and Alt-Tab switcher.
     * Rendered via Java2D into PNG bytes so icons are crisp even before any JavaFX Scene layout pass.
     */
    public static List<Image> windowIcons() {
        if (cachedWindowIcons != null) {
            return cachedWindowIcons;
        }
        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        List<Image> icons = new ArrayList<>(sizes.length);
        for (int size : sizes) {
            Image img = renderIconImage(size);
            if (img != null && !img.isError()) {
                icons.add(img);
            }
        }
        cachedWindowIcons = List.copyOf(icons);
        return cachedWindowIcons;
    }

    private static Image renderIconImage(int size) {
        try {
            BufferedImage bi = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = bi.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            double s = size / 64.0;
            double pad = 2.0 * s;
            double inner = size - pad * 2.0;
            double arc = 28.0 * s;

            RoundRectangle2D tile = new RoundRectangle2D.Double(pad, pad, inner, inner, arc, arc);
            g.setPaint(new GradientPaint(0, 0, new java.awt.Color(0x17, 0x25, 0x54),
                    size, size, new java.awt.Color(0x0b, 0x11, 0x20)));
            g.fill(tile);

            g.setColor(new java.awt.Color(0x60, 0xa5, 0xfa, 115));
            g.setStroke(new BasicStroke((float) Math.max(1.0, 2.0 * s)));
            g.draw(tile);

            // Flanking cobalt arch shoulders
            g.setColor(new java.awt.Color(0x3b, 0x82, 0xf6, 155));
            g.fill(awtPoly(s, 13.0, 22.0, 21.0, 22.0, 23.5, 44.0, 16.0, 44.0));
            g.fill(awtPoly(s, 51.0, 22.0, 43.0, 22.0, 40.5, 44.0, 48.0, 44.0));

            // Center keystone trapezoid
            g.setPaint(new GradientPaint(0, (float) (15.0 * s), new java.awt.Color(0xf8, 0xfa, 0xfc),
                    0, (float) (49.0 * s), new java.awt.Color(0xbf, 0xdb, 0xfe)));
            g.fill(awtPoly(s, 23.5, 15.0, 40.5, 15.0, 36.2, 49.0, 27.8, 49.0));

            g.dispose();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(bi, "png", out);
            return new Image(new ByteArrayInputStream(out.toByteArray()));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Path2D.Double awtPoly(double s, double... coords) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(coords[0] * s, coords[1] * s);
        for (int i = 2; i < coords.length; i += 2) {
            path.lineTo(coords[i] * s, coords[i + 1] * s);
        }
        path.closePath();
        return path;
    }

    private static Polygon scaledPolygon(double scale, double... coords) {
        double[] scaled = new double[coords.length];
        for (int i = 0; i < coords.length; i++) {
            scaled[i] = coords[i] * scale;
        }
        return new Polygon(scaled);
    }
}
