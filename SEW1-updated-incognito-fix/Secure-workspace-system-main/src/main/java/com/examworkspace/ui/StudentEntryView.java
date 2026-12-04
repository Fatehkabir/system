package com.examworkspace.ui;

import com.examworkspace.ExamWorkspaceApp;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/** Student entry after "Join as a student": guest, sign in, or create account. */
public class StudentEntryView extends HBox {

    public StudentEntryView(ExamWorkspaceApp app) {
        getStyleClass().add("auth-root");

        Label kicker = new Label("STUDENT WORKSPACE");
        kicker.getStyleClass().add("dash-kicker");
        Label title = new Label("Join an exam");
        title.getStyleClass().add("form-title");
        Label subtitle = new Label(
                "Continue as a guest with your name, or sign in with a student account.");
        subtitle.getStyleClass().add("form-subtitle");
        subtitle.setWrapText(true);

        TextField guestName = new TextField();
        guestName.setPromptText("Your name / username");

        Button guest = new Button("Continue as guest");
        guest.setDefaultButton(true);
        guest.setMaxWidth(Double.MAX_VALUE);
        guest.getStyleClass().addAll("primary", "lg");
        Motion.press(guest);
        guest.setOnAction(e -> {
            String name = guestName.getText() == null ? "" : guestName.getText().strip();
            if (name.isEmpty()) {
                app.showStudentDashboard(null);
            } else {
                app.showStudentDashboard(new com.examworkspace.model.Student(0L, name, name));
            }
        });

        VBox guestBox = new VBox(10, Ui.field("Name / Username", guestName), guest);

        Label or = new Label("OR");
        or.getStyleClass().add("or-label");
        Region lineLeft = new Region();
        Region lineRight = new Region();
        lineLeft.getStyleClass().add("or-line");
        lineRight.getStyleClass().add("or-line");
        HBox.setHgrow(lineLeft, Priority.ALWAYS);
        HBox.setHgrow(lineRight, Priority.ALWAYS);
        HBox divider = new HBox(10, lineLeft, or, lineRight);
        divider.setAlignment(Pos.CENTER);

        Button signIn = new Button("Student sign in");
        signIn.setMaxWidth(Double.MAX_VALUE);
        signIn.getStyleClass().addAll("quiet", "lg");
        Motion.press(signIn);
        signIn.setOnAction(e -> app.showStudentLogin());

        Button create = new Button("Create student account");
        create.setMaxWidth(Double.MAX_VALUE);
        create.getStyleClass().addAll("quiet", "lg");
        Motion.press(create);
        create.setOnAction(e -> app.showStudentRegister());

        Hyperlink back = new Hyperlink("Back to teacher sign in");
        back.setOnAction(e -> app.showLogin());
        HBox footer = new HBox(back);
        footer.setAlignment(Pos.CENTER);
        footer.getStyleClass().add("form-footer");

        Button serverBtn = new Button("Server: " + com.examworkspace.db.Database.getServerDisplayName(),
                Icons.of(Icons.SERVER, 13));
        serverBtn.getStyleClass().add("server-badge");
        Motion.press(serverBtn);
        serverBtn.setOnAction(e -> ServerConfigDialog.show(this, () ->
                serverBtn.setText("Server: " + com.examworkspace.db.Database.getServerDisplayName())));
        HBox serverFooter = new HBox(serverBtn);
        serverFooter.setAlignment(Pos.CENTER);

        VBox form = new VBox(15,
                new VBox(5, kicker, title, subtitle),
                guestBox,
                divider,
                new VBox(10, signIn, create),
                footer,
                serverFooter);
        AuthLayout.fill(this, form, AuthLayout.Role.STUDENT);
    }
}
