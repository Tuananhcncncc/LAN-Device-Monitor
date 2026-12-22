package com.landevicemonitor.server;

import javafx.application.Application;

/**
 * Independent entry point for the Monitoring Server desktop application.
 */
public final class ServerApp {

    private ServerApp() {
    }

    public static void main(String[] args) {
        Application.launch(ServerFxApplication.class, args);
    }
}
