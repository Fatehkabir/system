package com.examworkspace.ui;

import com.examworkspace.AppInfo;
import com.examworkspace.db.Database;
import com.examworkspace.net.LanDiscoveryService;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Dialog to view or configure the database server connection.
 * Supports auto-detecting the Teacher PC on Wi-Fi/LAN or entering a Device Name / IP manually.
 */
public final class ServerConfigDialog {

    private ServerConfigDialog() {}

    public static void show(Node owner, Runnable onConnected) {
        Dialog<Boolean> dialog = new Dialog<>();
        dialog.initOwner(Ui.windowOf(owner));
        dialog.setTitle(AppInfo.NAME + " \u2014 Server Connection Settings");
        dialog.setResizable(false);
        Theme.applyTo(dialog.getDialogPane());
        dialog.getDialogPane().setHeaderText(null);

        Label title = new Label("Exam Server Connection");
        title.getStyleClass().add("dialog-title");
        Label subtitle = new Label("Connect to the Teacher's PC over your local network (Wi-Fi or Ethernet).");
        subtitle.getStyleClass().add("dialog-message");
        subtitle.setWrapText(true);
        subtitle.setMaxWidth(450);

        Label currentLabel = new Label("Current: " + Database.getServerDisplayName());
        currentLabel.getStyleClass().add("status-text-info");

        TextField hostField = new TextField();
        hostField.setPromptText("Teacher PC Device Name or IP");
        hostField.setText(LanDiscoveryService.getLocalDeviceName());

        TextField portField = new TextField("5432");
        portField.setPromptText("5432");
        portField.setPrefWidth(88);

        TextField userField = new TextField("examuser");
        PasswordBox passField = new PasswordBox("Database password");
        passField.textProperty().set("StrongPassword123!");

        Label statusMsg = new Label();
        statusMsg.setWrapText(true);
        statusMsg.setMaxWidth(450);
        statusMsg.setVisible(false);
        statusMsg.managedProperty().bind(statusMsg.visibleProperty());

        Region wifiIcon = Icons.of(Icons.WIFI, 14);
        Button autoDetectBtn = new Button("Auto-Detect on Wi-Fi", wifiIcon);
        autoDetectBtn.getStyleClass().addAll("quiet", "sm");
        Motion.press(autoDetectBtn);

        autoDetectBtn.setOnAction(e -> {
            autoDetectBtn.setDisable(true);
            setStatus(statusMsg, "Scanning local network for Teacher PC\u2026", "status-text-muted");

            Ui.runAsync(
                () -> LanDiscoveryService.discover(3000),
                discovered -> {
                    autoDetectBtn.setDisable(false);
                    if (discovered != null) {
                        hostField.setText(discovered.ipAddress());
                        portField.setText(String.valueOf(discovered.port()));
                        setStatus(statusMsg, "Found Teacher PC: " + discovered.hostName()
                                + " (" + discovered.ipAddress() + ")", "status-text-ok");
                    } else {
                        setStatus(statusMsg, "No teacher broadcast found. Ensure " + AppInfo.NAME
                                + " is open on the Teacher PC on the same network.", "status-text-warn");
                    }
                },
                err -> {
                    autoDetectBtn.setDisable(false);
                    setStatus(statusMsg, "Auto-detect failed: " + err.getMessage(), "status-text-bad");
                }
            );
        });

        Label colon = new Label(":");
        colon.getStyleClass().add("time-colon");
        HBox hostPortBox = new HBox(8, hostField, colon, portField);
        HBox.setHgrow(hostField, Priority.ALWAYS);
        hostPortBox.setAlignment(Pos.CENTER_LEFT);

        VBox form = new VBox(12,
                new VBox(4, title, subtitle),
                new HBox(10, currentLabel, Ui.spacer(), autoDetectBtn),
                Ui.field("Teacher PC Name or IP", hostPortBox),
                Ui.field("Database User", userField),
                Ui.field("Database Password", passField),
                statusMsg
        );
        ((HBox) form.getChildren().get(1)).setAlignment(Pos.CENTER_LEFT);
        form.getStyleClass().add("dialog-content");
        form.setPrefWidth(470);

        dialog.getDialogPane().setContent(form);

        ButtonType connectType = new ButtonType("Connect & Save", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelType = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(cancelType, connectType);

        Button connectBtn = (Button) dialog.getDialogPane().lookupButton(connectType);
        connectBtn.getStyleClass().add("primary");
        Motion.press(connectBtn);

        connectBtn.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            String host = hostField.getText() == null ? "" : hostField.getText().trim();
            if (host.isEmpty()) {
                setStatus(statusMsg, "Please enter a device name or IP.", "status-text-bad");
                Motion.shake(hostField);
                return;
            }
            int parsedPort;
            try {
                parsedPort = Integer.parseInt(portField.getText().trim());
            } catch (Exception ex) {
                parsedPort = 5432;
            }
            final int port = parsedPort;
            String user = userField.getText().trim();
            String pass = passField.getText();
            String url = "jdbc:postgresql://" + host + ":" + port + "/examworkspace";

            connectBtn.setDisable(true);
            setStatus(statusMsg, "Testing connection to " + host + "\u2026", "status-text-muted");

            Ui.runAsync(
                () -> Database.testConnection(url, user, pass),
                success -> {
                    connectBtn.setDisable(false);
                    if (Boolean.TRUE.equals(success)) {
                        Database.saveConfig(url, user, pass);
                        dialog.setResult(Boolean.TRUE);
                        dialog.close();
                        if (onConnected != null) {
                            onConnected.run();
                        }
                    } else {
                        setStatus(statusMsg, "Could not connect to " + host + ":" + port
                                + ". Check device name and network.", "status-text-bad");
                        Motion.shake(statusMsg);
                    }
                },
                err -> {
                    connectBtn.setDisable(false);
                    setStatus(statusMsg, "Connection failed: " + err.getMessage(), "status-text-bad");
                    Motion.shake(statusMsg);
                }
            );
        });

        dialog.showAndWait();
    }

    private static void setStatus(Label label, String text, String styleClass) {
        label.setText(text);
        label.getStyleClass().removeAll("status-text-ok", "status-text-warn", "status-text-bad", "status-text-info", "status-text-muted");
        label.getStyleClass().add(styleClass);
        label.setVisible(true);
    }
}
