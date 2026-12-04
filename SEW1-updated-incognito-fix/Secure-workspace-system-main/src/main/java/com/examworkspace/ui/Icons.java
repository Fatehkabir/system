package com.examworkspace.ui;

import javafx.scene.layout.Region;

/**
 * Crisp 24x24 vector icons rendered as {@link Region}s through CSS {@code -fx-shape},
 * inheriting color cleanly across Dark Fluent and Windows 11 Light themes.
 */
public final class Icons {

    public static final String LOGO = "M5 13.18v4L12 21l7-3.82v-4L12 17l-7-3.82zM12 3L1 9l11 6 9-4.91V17h2V9L12 3z";
    public static final String DASHBOARD = "M3 13h8V3H3v10zm0 8h8v-6H3v6zm10 0h8V11h-8v10zm0-18v6h8V3h-8z";
    public static final String APPS = "M4 8h4V4H4v4zm6 12h4v-4h-4v4zm-6 0h4v-4H4v4zm0-6h4v-4H4v4zm6 0h4v-4h-4v4z"
            + "m6-10v4h4V4h-4zm-6 4h4V4h-4v4zm6 6h4v-4h-4v4zm0 6h4v-4h-4v4z";
    public static final String ROOM = "M10 4H4c-1.1 0-2 0.9-2 2v12c0 1.1 0.9 2 2 2h16c1.1 0 2-0.9 2-2V8"
            + "c0-1.1-0.9-2-2-2h-8l-2-2z";
    public static final String FOLDER = ROOM;
    public static final String PLUS = "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z";
    public static final String SEARCH = "M10 2C5.58 2 2 5.58 2 10s3.58 8 8 8c1.85 0 3.55-0.63 4.9-1.69l5.4 5.39"
            + "L21.71 20.29l-5.39-5.4C17.37 13.55 18 11.85 18 10c0-4.42-3.58-8-8-8zm0 2c3.31 0 6 2.69 6 6"
            + "s-2.69 6-6 6-6-2.69-6-6 2.69-6 6-6z";
    public static final String EDIT = "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04"
            + "c0.39-0.39 0.39-1.02 0-1.41l-2.34-2.34c-0.39-0.39-1.02-0.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z";
    public static final String TRASH = "M6 19c0 1.1 0.9 2 2 2h8c1.1 0 2-0.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z";
    public static final String PLAY = "M8 5v14l11-7z";
    public static final String LOGOUT = "M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5zM4 5h8V3H4"
            + "c-1.1 0-2 0.9-2 2v14c0 1.1 0.9 2 2 2h8v-2H4V5z";
    public static final String CHEVRON_RIGHT = "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z";
    public static final String CHECK = "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2z"
            + "m-2 15l-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z";
    public static final String WARNING = "M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z";
    public static final String LOCK = "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 0.9-2 2v10"
            + "c0 1.1 0.9 2 2 2h12c1.1 0 2-0.9 2-2V10c0-1.1-0.9-2-2-2zM12 17c-1.1 0-2-0.9-2-2s0.9-2 2-2"
            + " 2 0.9 2 2-0.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1s3.1 1.39 3.1 3.1v2z";
    public static final String UNLOCK = "M18 8h-1V6c0-2.76-2.24-5-5-5-2.28 0-4.27 1.54-4.84 3.75l1.94 0.5C9.46 3.92"
            + " 10.63 3 12 3c1.66 0 3 1.34 3 3v2H6c-1.1 0-2 0.9-2 2v10c0 1.1 0.9 2 2 2h12c1.1 0 2-0.9 2-2V10"
            + "c0-1.1-0.9-2-2-2zm-6 9c-1.1 0-2-0.9-2-2s0.9-2 2-2 2 0.9 2 2-0.9 2-2 2z";
    public static final String REFRESH = "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8"
            + "c3.73 0 6.84-2.55 7.73-6h-2.08C16.73 16.09 14.54 18 12 18c-3.31 0-6-2.69-6-6s2.69-6 6-6"
            + "c1.66 0 3.14 0.69 4.22 1.78L13 11h7V4l-2.35 2.35z";
    public static final String FILE = "M14 2H6c-1.1 0-2 0.9-2 2v16c0 1.1 0.9 2 2 2h12c1.1 0 2-0.9 2-2V8l-6-6z"
            + "m2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z";
    public static final String EYE = "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5"
            + "c-1.73-4.39-6-7.5-11-7.5zM12 17c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"
            + "m0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z";
    public static final String EYE_OFF = "M12 7c2.76 0 5 2.24 5 5 0 0.65-0.13 1.26-0.36 1.83l2.92 2.92"
            + "c1.51-1.26 2.7-2.89 3.43-4.75-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74 0.25-3.98 0.7l2.16 2.16"
            + "C10.74 7.13 11.35 7 12 7zM2 4.27l2.28 2.28 0.46 0.46C3.08 8.3 1.78 10.02 1 12"
            + "c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-0.3 4.38-0.84l0.42 0.42L19.73 22 21 20.73 3.27 3 2 4.27z"
            + "M7.53 9.8l1.55 1.55c-0.05 0.21-0.08 0.43-0.08 0.65 0 1.66 1.34 3 3 3 0.22 0 0.44-0.03 0.65-0.08"
            + "l1.55 1.55c-0.67 0.33-1.41 0.53-2.2 0.53-2.76 0-5-2.24-5-5 0-0.79 0.2-1.53 0.53-2.2z";
    public static final String MONITOR = "M20 18c1.1 0 2-0.9 2-2V6c0-1.1-0.9-2-2-2H4c-1.1 0-2 0.9-2 2v10"
            + "c0 1.1 0.9 2 2 2H0v2h24v-2h-4zM4 6h16v10H4V6z";
    public static final String SUN = "M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5z"
            + "M2 13h2c0.55 0 1-0.45 1-1s-0.45-1-1-1H2c-0.55 0-1 0.45-1 1s0.45 1 1 1zm18 0h2c0.55 0 1-0.45 1-1"
            + "s-0.45-1-1-1h-2c-0.55 0-1 0.45-1 1s0.45 1 1 1zM11 2v2c0 0.55 0.45 1 1 1s1-0.45 1-1V2c0-0.55-0.45-1-1-1"
            + "s-1 0.45-1 1zm0 18v2c0 0.55 0.45 1 1 1s1-0.45 1-1v-2c0-0.55-0.45-1-1-1s-1 0.45-1 1zM5.99 4.58"
            + "c-0.39-0.39-1.03-0.39-1.41 0-0.39 0.39-0.39 1.03 0 1.41l1.06 1.06c0.39 0.39 1.03 0.39 1.41 0"
            + "s0.39-1.03 0-1.41L5.99 4.58zm12.37 12.37c-0.39-0.39-1.03-0.39-1.41 0-0.39 0.39-0.39 1.03 0 1.41"
            + "l1.06 1.06c0.39 0.39 1.03 0.39 1.41 0 0.39-0.39 0.39-1.03 0-1.41l-1.06-1.06zm1.06-10.96"
            + "c0.39-0.39 0.39-1.03 0-1.41-0.39-0.39-1.03-0.39-1.41 0l-1.06 1.06c-0.39 0.39-0.39 1.03 0 1.41"
            + "s1.03 0.39 1.41 0l1.06-1.06zM7.05 18.36c0.39-0.39 0.39-1.03 0-1.41-0.39-0.39-1.03-0.39-1.41 0"
            + "l-1.06 1.06c-0.39 0.39-0.39 1.03 0 1.41s1.03 0.39 1.41 0l1.06-1.06z";
    public static final String MOON = "M12 3a9 9 0 1 0 9 9c0-0.46-0.04-0.92-0.1-1.36a5.389 5.389 0 0 1-4.4 2.26"
            + " 5.403 5.403 0 0 1-3.14-9.8c-0.44-0.06-0.9-0.1-1.36-0.1z";
    public static final String GLOBE = "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2z"
            + "m-1 17.93c-3.95-0.49-7-3.85-7-7.93 0-0.62 0.08-1.21 0.21-1.79L9 15v1c0 1.1 0.9 2 2 2v1.93z"
            + "m6.9-2.54c-0.26-0.81-1-1.39-1.9-1.39h-1v-3c0-0.55-0.45-1-1-1H8v-2h2c0.55 0 1-0.45 1-1V7h2"
            + "c1.1 0 2-0.9 2-2v-0.41c2.93 1.19 5 4.06 5 7.41 0 2.08-0.8 3.97-2.1 5.39z";
    public static final String SERVER = "M4 4h16c1.1 0 2 0.9 2 2v4c0 1.1-0.9 2-2 2H4c-1.1 0-2-0.9-2-2V6c0-1.1 0.9-2 2-2z"
            + "m0 10h16c1.1 0 2 0.9 2 2v4c0 1.1-0.9 2-2 2H4c-1.1 0-2-0.9-2-2v-4c0-1.1 0.9-2 2-2z"
            + "m2-7v2h2V7H6zm0 10v2h2v-2H6z";
    public static final String WIFI = "M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9z"
            + "m8 8l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zm-4-4l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.87 9.14 5 13z";
    public static final String SHIELD = "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4z";
    public static final String SHIELD_ALERT = "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4z"
            + "m1 15h-2v-2h2v2zm0-4h-2V7h2v5z";
    public static final String COPY = "M16 1H4c-1.1 0-2 0.9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 0.9-2 2v14"
            + "c0 1.1 0.9 2 2 2h11c1.1 0 2-0.9 2-2V7c0-1.1-0.9-2-2-2zm0 16H8V7h11v14z";
    public static final String USERS = "M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5c-1.66 0-3 1.34-3 3s1.34 3 3 3z"
            + "m-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5C6.34 5 5 6.34 5 8s1.34 3 3 3z"
            + "m0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5z"
            + "m8 0c-0.29 0-0.62 0.02-0.97 0.05 1.16 0.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z";
    public static final String EDIT_DOC = "M14 2H6c-1.1 0-2 0.9-2 2v16c0 1.1 0.9 2 2 2h12c1.1 0 2-0.9 2-2V8l-6-6z"
            + "m-1 7V3.5L18.5 9H13zm-5 7h8v-1.5H8V16zm0-3h8v-1.5H8V13zm0-3h4V8.5H8V10z";
    public static final String SAVE = "M17 3H5c-1.11 0-2 0.9-2 2v14c0 1.1 0.89 2 2 2h14c1.1 0 2-0.9 2-2V7l-4-4z"
            + "m-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z";
    public static final String SEND = "M2.01 21L23 12 2.01 3 2 10l15 2-15 2z";
    public static final String DOWNLOAD = "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z";
    public static final String CALENDAR = "M19 4h-1V2h-2v2H8V2H6v2H5c-1.1 0-2 0.9-2 2v14c0 1.1 0.9 2 2 2h14"
            + "c1.1 0 2-0.9 2-2V6c0-1.1-0.9-2-2-2zm0 16H5V10h14v10zm0-12H5V6h14v2z";
    public static final String CLOCK = "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12"
            + "S17.52 2 11.99 2zM12 20c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zm0.5-13H11v6l5.25 3.15"
            + " 0.75-1.23-4.5-2.67z";
    public static final String CLOSE = "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19"
            + " 12 13.41 17.59 19 19 17.59 13.41 12z";
    public static final String CODE = "M9.4 16.6L4.8 12l4.6-4.6L8 6l-6 6 6 6 1.4-1.4zm5.2 0l4.6-4.6-4.6-4.6L16 6l6 6-6 6-1.4-1.4z";
    public static final String STOP = "M6 6h12v12H6z";

    private Icons() {
    }

    public static Region of(String svgPath, double size, String... extraStyleClasses) {
        Region icon = new Region();
        icon.getStyleClass().add("icon");
        icon.getStyleClass().addAll(extraStyleClasses);
        icon.setStyle(shapeStyle(svgPath));
        icon.setMinSize(size, size);
        icon.setPrefSize(size, size);
        icon.setMaxSize(size, size);
        icon.setMouseTransparent(true);
        return icon;
    }

    public static String shapeStyle(String svgPath) {
        return "-fx-shape: \"" + svgPath + "\";";
    }
}
