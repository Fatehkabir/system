package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Role-aware split layout shared by Teacher and Student authentication screens:
 * branded Keystone hero panel on the left, scroll-safe form card and theme toggle on the right.
 */
final class AuthLayout {

    enum Role {
        TEACHER, STUDENT
    }

    private AuthLayout() {
    }

    static void fill(HBox root, VBox form) {
        fill(root, form, Role.TEACHER);
    }

    static void fill(HBox root, VBox form, Role role) {
        root.getStyleClass().add("auth-root");
        form.getStyleClass().add("auth-card");
        root.setSpacing(20);
        form.setMaxWidth(420);
        form.setPrefWidth(410);
        form.setMaxHeight(Region.USE_PREF_SIZE);

        Button themeToggle = Ui.themeToggleButton(true);
        HBox topBar = new HBox(Ui.spacer(), themeToggle);
        topBar.setAlignment(Pos.CENTER_RIGHT);

        StackPane cardHolder = new StackPane(form);
        cardHolder.setAlignment(Pos.CENTER);
        cardHolder.getStyleClass().add("auth-form-area");

        ScrollPane formScroll = new ScrollPane(cardHolder);
        formScroll.setFitToWidth(true);
        formScroll.setFitToHeight(true);
        formScroll.getStyleClass().add("edge-to-edge");
        VBox.setVgrow(formScroll, Priority.ALWAYS);

        VBox rightColumn = new VBox(8, topBar, formScroll);
        HBox.setHgrow(rightColumn, Priority.ALWAYS);

        root.getChildren().setAll(hero(role), rightColumn);
        Motion.modalEnter(form);
    }

    private static VBox hero(Role role) {
        boolean student = role == Role.STUDENT;
        HBox brand = BrandMark.lockup(38, student ? "STUDENT WORKSPACE" : "TEACHER CONSOLE");

        Label headline = new Label(student
                ? "Focused, distraction-free\nexam sessions."
                : "Configure secure rooms\nfor every exam.");
        headline.getStyleClass().add("hero-headline");

        Label blurb = new Label(student
                ? "Join your instructor's scheduled exam room, launch approved applications, and write directly in the built-in answer sheet."
                : "Schedule assessment rooms, choose permitted applications and websites, and monitor live student integrity in real time.");
        blurb.getStyleClass().add("hero-blurb");
        blurb.setWrapText(true);
        blurb.setMaxWidth(315);

        VBox features = student
                ? new VBox(14,
                        feature(Icons.LOCK, "Verified room entry", "Join using your student account or roll number and room password."),
                        feature(Icons.APPS, "Approved apps & sites", "Launch permitted programs and browse only teacher-approved URLs."),
                        feature(Icons.EDIT_DOC, "Built-in answer sheet", "Auto-saves locally and submits a formatted Word document directly."))
                : new VBox(14,
                        feature(Icons.ROOM, "Exam rooms & schedules", "Create, schedule, and manage private rooms per assessment."),
                        feature(Icons.SHIELD, "Real-time monitoring", "Detect unauthorized apps or websites with automatic screenshots and locks."),
                        feature(Icons.MONITOR, "Broadcast & submissions", "Share your screen over LAN and download student submissions in one ZIP."));

        Label footnote = new Label(AppInfo.NAME + "  \u00b7  " + AppInfo.TAGLINE);
        footnote.getStyleClass().add("hero-footnote");

        Region topGap = new Region();
        VBox.setVgrow(topGap, Priority.ALWAYS);
        Region bottomGap = new Region();
        VBox.setVgrow(bottomGap, Priority.ALWAYS);

        VBox hero = new VBox(14, brand, topGap, headline, blurb, features, bottomGap, footnote);
        hero.getStyleClass().add("auth-hero");
        hero.setMaxHeight(Double.MAX_VALUE);
        return hero;
    }

    private static HBox feature(String svgPath, String title, String description) {
        StackPane tile = new StackPane(Icons.of(svgPath, 16, "icon-accent"));
        tile.getStyleClass().add("hero-feature-icon");

        Label heading = new Label(title);
        heading.getStyleClass().add("hero-feature-title");
        Label body = new Label(description);
        body.getStyleClass().add("hero-feature-text");
        body.setWrapText(true);

        VBox text = new VBox(2, heading, body);
        text.setMaxWidth(260);
        HBox row = new HBox(12, tile, text);
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }
}
