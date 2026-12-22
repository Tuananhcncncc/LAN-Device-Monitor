package com.landevicemonitor.agent;

import javafx.application.Application;

/**
 * Independent entry point for the Monitoring Agent desktop application.
 */
public final class AgentApp {

    private AgentApp() {
    }

    public static void main(String[] args) {
        Application.launch(AgentFxApplication.class, args);
    }
}
