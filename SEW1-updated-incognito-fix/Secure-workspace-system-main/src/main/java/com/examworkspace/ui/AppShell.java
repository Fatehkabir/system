package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import com.examworkspace.model.Teacher;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/** Unified docked Windows 11 navigation rail shared by signed-in teacher screens. */
abstract class AppShell extends BorderPane {

    protected AppShell(ExamWorkspaceApp app, Teacher teacher, String activeRoom) {
        getStyleClass().add("dash-shell");
        setLeft(sidebar(app, teacher, activeRoom));
    }

    /** Places the page header and its content body in the workspace area. */
    protected void setPage(Node header, Node body) {
        VBox page = new VBox(16, header, body);
        page.getStyleClass().addAll("page", "dash-main");
        VBox.setVgrow(body, Priority.ALWAYS);
        setCenter(page);
    }

    private static VBox sidebar(ExamWorkspaceApp app, Teacher teacher, String activeRoom) {
        HBox brand = BrandMark.lockup(36, "TEACHER CONSOLE");

        Label section = new Label("WORKSPACE");
        section.getStyleClass().add("side-section");
        Button allRooms = navItem(Icons.DASHBOARD, "Exam Rooms", activeRoom == null);
        allRooms.setOnAction(e -> app.showDashboard(teacher));

        VBox nav = new VBox(4, section, allRooms);
        if (activeRoom != null) {
            Label activeHeading = new Label("ACTIVE ROOM");
            activeHeading.getStyleClass().add("side-section");
            Button current = navItem(Icons.SHIELD, activeRoom, true);
            current.setMouseTransparent(true);
            nav.getChildren().addAll(activeHeading, current);
        }

        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);

        Button themeToggle = Ui.themeToggleButton(false);

        Ui.Avatar avatar = new Ui.Avatar(34);
        avatar.setName(teacher.fullName());
        Label name = new Label(teacher.fullName());
        name.getStyleClass().add("user-name");
        Label handle = new Label("@" + teacher.username());
        handle.getStyleClass().add("user-handle");
        VBox identity = new VBox(1, name, handle);
        identity.setMinWidth(0);
        HBox.setHgrow(identity, Priority.ALWAYS);

        Button logout = Ui.iconButton(Icons.LOGOUT, "Sign out");
        logout.getStyleClass().add("icon-button-on-dark");
        logout.setOnAction(e -> app.showLogin());

        HBox userCard = new HBox(10, avatar, identity, logout);
        userCard.setAlignment(Pos.CENTER_LEFT);
        userCard.getStyleClass().add("side-user");

        VBox footer = new VBox(8, themeToggle, userCard);
        footer.getStyleClass().add("side-footer");

        VBox sidebar = new VBox(14, brand, nav, grow, footer);
        sidebar.getStyleClass().add("nav-rail");
        return sidebar;
    }

    static Button navItem(String svgPath, String text, boolean active) {
        Region indicator = new Region();
        indicator.getStyleClass().add("nav-indicator");
        if (active) {
            indicator.getStyleClass().add("nav-indicator-active");
        }
        Label label = new Label(text);
        label.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(label, Priority.ALWAYS);

        HBox row = new HBox(9, indicator, Icons.of(svgPath, 16), label);
        row.setAlignment(Pos.CENTER_LEFT);

        Button item = new Button();
        item.setGraphic(row);
        item.getStyleClass().add("nav-item");
        if (active) {
            item.getStyleClass().add("nav-item-active");
        }
        item.setMaxWidth(Double.MAX_VALUE);
        item.setAlignment(Pos.CENTER_LEFT);
        item.setMinWidth(0);
        Motion.press(item);
        return item;
    }
}
