package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.model.Student;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/** Student counterpart to {@link AppShell}: unified docked Windows 11 navigation rail. */
abstract class StudentShell extends BorderPane {

    protected StudentShell(ExamWorkspaceApp app, Student student, String activeRoom) {
        getStyleClass().add("dash-shell");
        setLeft(sidebar(app, student, activeRoom));
    }

    protected void setPage(Node header, Node body) {
        VBox page = new VBox(16, header, body);
        page.getStyleClass().addAll("page", "dash-main");
        VBox.setVgrow(body, Priority.ALWAYS);
        setCenter(page);
    }

    private static VBox sidebar(ExamWorkspaceApp app, Student student, String activeRoom) {
        HBox brand = BrandMark.lockup(36, "STUDENT PORTAL");

        Label section = new Label("WORKSPACE");
        section.getStyleClass().add("side-section");
        Button available = AppShell.navItem(Icons.DASHBOARD, "Available rooms", activeRoom == null);
        available.setOnAction(e -> app.showStudentDashboard(student));

        VBox nav = new VBox(4, section, available);
        if (activeRoom != null) {
            Label activeHeading = new Label("ACTIVE ROOM");
            activeHeading.getStyleClass().add("side-section");
            Button current = AppShell.navItem(Icons.SHIELD, activeRoom, true);
            current.setMouseTransparent(true);
            nav.getChildren().addAll(activeHeading, current);
        }

        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);

        Button themeToggle = Ui.themeToggleButton(false);

        String displayName = (student != null && !student.fullName().isBlank()) ? student.fullName() : "Guest Student";
        String handleText = (student != null && !student.username().isBlank()) ? "@" + student.username() : "Guest session";
        Ui.Avatar avatar = new Ui.Avatar(34);
        avatar.setName(displayName);
        Label name = new Label(displayName);
        name.getStyleClass().add("user-name");
        Label handle = new Label(handleText);
        handle.getStyleClass().add("user-handle");
        VBox identity = new VBox(1, name, handle);
        identity.setMinWidth(0);
        HBox.setHgrow(identity, Priority.ALWAYS);

        Button logout = Ui.iconButton(Icons.LOGOUT, "Sign out");
        logout.getStyleClass().add("icon-button-on-dark");
        logout.setOnAction(e -> {
            com.examworkspace.submission.SubmissionService.cleanupAllLocalWorkspaces();
            app.showStudentEntry();
        });

        HBox userCard = new HBox(10, avatar, identity, logout);
        userCard.setAlignment(Pos.CENTER_LEFT);
        userCard.getStyleClass().add("side-user");

        VBox footer = new VBox(8, themeToggle, userCard);
        footer.getStyleClass().add("side-footer");

        VBox sidebar = new VBox(14, brand, nav, grow, footer);
        sidebar.getStyleClass().add("nav-rail");
        return sidebar;
    }
}
