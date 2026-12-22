package com.landevicemonitor.server.controller;

/**
 * Navigation sections in the Monitoring Server sidebar.
 */
public enum ServerSection {
    DASHBOARD("Dashboard"),
    DEVICES("Devices"),
    CHAT("Chat"),
    EVENTS("Events"),
    STATISTICS("Statistics"),
    SETTINGS("Settings"),
    ABOUT("About");

    private final String title;

    ServerSection(String title) {
        this.title = title;
    }

    public String getTitle() {
        return title;
    }
}
