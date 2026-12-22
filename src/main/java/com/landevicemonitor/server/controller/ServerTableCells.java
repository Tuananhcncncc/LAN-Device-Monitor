package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.util.Callback;

/**
 * Shared JavaFX TableView cell factories for status and severity badges.
 */
public final class ServerTableCells {

    private ServerTableCells() {
    }

    public static <T> Callback<TableColumn<T, String>, TableCell<T, String>> deviceStatusBadgeFactory() {
        return col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label badge = new Label(item);
                    String styleClass = switch (DeviceStatus.valueOf(item)) {
                        case ONLINE -> "badge-online";
                        case OFFLINE -> "badge-offline";
                        case UNKNOWN -> "badge-neutral";
                    };
                    badge.getStyleClass().addAll("badge", styleClass);
                    setGraphic(badge);
                    setText(null);
                }
            }
        };
    }

    public static <T> Callback<TableColumn<T, String>, TableCell<T, String>> eventSeverityBadgeFactory() {
        return col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label badge = new Label(item);
                    String style = switch (EventSeverity.valueOf(item)) {
                        case INFO -> "badge-connecting";
                        case WARNING -> "badge-offline";
                        case ERROR -> "badge-error";
                    };
                    badge.getStyleClass().addAll("badge", style);
                    setGraphic(badge);
                    setText(null);
                }
            }
        };
    }
}
