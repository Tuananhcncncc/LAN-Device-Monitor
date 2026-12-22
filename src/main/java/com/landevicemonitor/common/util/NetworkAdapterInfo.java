package com.landevicemonitor.common.util;

/**
 * Snapshot of an active IPv4 network adapter discovered on the Agent host.
 */
public record NetworkAdapterInfo(
        String interfaceName,
        String displayName,
        String ipv4Address,
        short networkPrefixLength,
        boolean up,
        boolean loopback,
        boolean virtualSubInterface,
        boolean pointToPoint,
        boolean hasDefaultGateway,
        boolean virtualAdapter,
        boolean physicalHint
) {
    /**
     * Returns {@code true} when this adapter is active, non-loopback, and holds a valid selectable IPv4 address.
     */
    public boolean isEligible() {
        return up && !loopback && NetworkUtils.isValidSelectableIpv4(ipv4Address);
    }

    /**
     * Returns {@code true} when this adapter is eligible and not classified as virtual/tunnel/hypervisor.
     */
    public boolean isPhysicalCandidate() {
        return isEligible() && !virtualAdapter;
    }

    /**
     * Human-readable Vietnamese category label for UI display.
     */
    public String categoryLabel() {
        if (virtualAdapter) {
            return "Ảo / Tunnel";
        }
        return hasDefaultGateway ? "Vật lý • Gateway" : "Vật lý";
    }

    /**
     * Formatted summary shown inside the Agent NIC selection dropdown.
     */
    public String formatDisplayLabel() {
        String label = (displayName != null && !displayName.isBlank()) ? displayName : interfaceName;
        return label + " — " + ipv4Address + " [" + categoryLabel() + "]";
    }
}
