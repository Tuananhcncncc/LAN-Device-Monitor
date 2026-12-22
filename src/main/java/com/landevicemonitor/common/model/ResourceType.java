package com.landevicemonitor.common.model;

/**
 * Hardware resource types monitored for threshold alerts.
 */
public enum ResourceType {
    CPU("CPU", "%"),
    RAM("RAM", "%");

    private final String displayName;
    private final String unit;

    ResourceType(String displayName, String unit) {
        this.displayName = displayName;
        this.unit = unit;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getUnit() {
        return unit;
    }
}
