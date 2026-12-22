package com.landevicemonitor.common.util;

import java.util.List;

/**
 * Result of resolving the best IPv4 address and available network adapters for an Agent.
 */
public record IpSelectionResult(
        NetworkAdapterInfo selectedAdapter,
        String selectedIp,
        List<NetworkAdapterInfo> availableAdapters,
        List<NetworkAdapterInfo> physicalAdapters,
        boolean ambiguousPhysicalChoice,
        boolean autoSelected,
        String statusMessage
) {
    public IpSelectionResult {
        availableAdapters = availableAdapters != null ? List.copyOf(availableAdapters) : List.of();
        physicalAdapters = physicalAdapters != null ? List.copyOf(physicalAdapters) : List.of();
        selectedIp = (selectedIp != null && !selectedIp.isBlank()) ? selectedIp : "N/A";
    }

    public boolean hasValidIp() {
        return NetworkUtils.isValidSelectableIpv4(selectedIp);
    }
}
