package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.ui.components.AppWindowUtils;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/**
 * About view summarizing application version, architecture, and operational scope.
 */
public final class AboutPane extends VBox {

    public AboutPane() {
        setSpacing(14);
        getStyleClass().add("content-area");

        Label title = new Label("Giới thiệu " + AppConstants.APP_NAME);
        title.getStyleClass().add("card-title");

        GridPane info = AppWindowUtils.createInfoGrid();
        AppWindowUtils.addInfoRow(info, 0, "Tên ứng dụng:", AppConstants.APP_NAME + " — Monitoring Server");
        AppWindowUtils.addInfoRow(info, 1, "Phiên bản:", AppConstants.APP_VERSION);
        AppWindowUtils.addInfoRow(info, 2, "Protocol TCP:", "JSON UTF-8 newline-delimited (v"
                + AppConstants.PROTOCOL_VERSION + ", tối đa 16 KB/frame)");
        AppWindowUtils.addInfoRow(info, 3, "Cơ sở dữ liệu:", "SQLite (data/lan_monitor.db, chỉ Server truy cập)");
        AppWindowUtils.addInfoRow(info, 4, "Metrics phần cứng:", "OSHI (CPU delta tick & RAM trên Agent)");
        AppWindowUtils.addInfoRow(info, 5, "Java / JavaFX Runtime:",
                System.getProperty("java.version") + " / " + AppWindowUtils.getJavaFxVersion());

        Label scopeNote = new Label(
                "Phạm vi đồ án: Giám sát kết nối Agent qua TCP trong mạng LAN đáng tin cậy (không mã hóa TLS ở v1.0). "
                        + "Trạng thái Offline có nghĩa Server không nhận heartbeat hợp lệ quá timeout, không kết luận chắc chắn máy đã tắt. "
                        + "Hệ thống không hỗ trợ điều khiển máy tính từ xa hay thực thi lệnh."
        );
        scopeNote.getStyleClass().add("muted-label");
        scopeNote.setWrapText(true);

        VBox card = new VBox(12, title, info, scopeNote);
        card.getStyleClass().add("card");
        getChildren().add(card);
    }
}
