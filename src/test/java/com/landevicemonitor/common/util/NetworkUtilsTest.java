package com.landevicemonitor.common.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkUtilsTest {

    @Test
    void prefersPhysicalAdapterWithDefaultGatewayOverVirtualBoxAndDisconnectedNic() {
        List<NetworkAdapterInfo> adapters = List.of(
                new NetworkAdapterInfo(
                        "eth2", "VirtualBox Host-Only Ethernet Adapter", "192.168.56.1",
                        (short) 24, true, false, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "eth1", "Killer E2600 Gigabit Ethernet Controller", "192.168.1.50",
                        (short) 24, false, false, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "wlan2", "Intel(R) Wi-Fi 6 AX201 160MHz", "192.168.61.198",
                        (short) 24, true, false, false, false, false, false, false)
        );

        IpSelectionResult result = NetworkUtils.selectBestAdapter(
                adapters,
                "192.168.61.1",
                "192.168.61.198"
        );

        assertTrue(result.hasValidIp());
        assertEquals("192.168.61.198", result.selectedIp());
        assertNotNull(result.selectedAdapter());
        assertEquals("wlan2", result.selectedAdapter().interfaceName());
        assertTrue(result.selectedAdapter().hasDefaultGateway());
        assertFalse(result.ambiguousPhysicalChoice());
        assertEquals(1, result.physicalAdapters().size());
    }

    @Test
    void worksIndependentlyOnDifferentWindowsHardwareAndSubnets() {
        List<NetworkAdapterInfo> anotherWindowsPc = List.of(
                new NetworkAdapterInfo(
                        "veth0", "Hyper-V Virtual Ethernet Adapter", "172.24.0.1",
                        (short) 20, true, false, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "vmnet1", "VMware Network Adapter VMnet1", "192.168.133.1",
                        (short) 24, true, false, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "eth4", "Realtek PCIe GbE Family Controller", "10.15.20.42",
                        (short) 24, true, false, false, false, false, false, false)
        );

        IpSelectionResult result = NetworkUtils.selectBestAdapter(
                anotherWindowsPc,
                "10.15.20.1",
                "10.15.20.42"
        );

        assertTrue(result.hasValidIp());
        assertEquals("10.15.20.42", result.selectedIp());
        assertEquals("Realtek PCIe GbE Family Controller", result.selectedAdapter().displayName());
        assertTrue(result.selectedAdapter().hasDefaultGateway());
    }

    @Test
    void detectsSingleActivePhysicalAdapterCleanly() {
        List<NetworkAdapterInfo> adapters = List.of(
                new NetworkAdapterInfo(
                        "lo", "Software Loopback Interface 1", "127.0.0.1",
                        (short) 8, true, true, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "eth0", "Realtek PCIe GbE Family Controller", "192.168.10.25",
                        (short) 24, true, false, false, false, false, false, false),
                new NetworkAdapterInfo(
                        "wlan0", "MediaTek Wi-Fi 6 MT7921", "192.168.1.44",
                        (short) 24, false, false, false, false, false, false, false)
        );

        IpSelectionResult result = NetworkUtils.selectBestAdapter(adapters, null, null);

        assertTrue(result.hasValidIp());
        assertEquals("192.168.10.25", result.selectedIp());
        assertEquals(1, result.physicalAdapters().size());
        assertFalse(result.ambiguousPhysicalChoice());
    }

    @Test
    void neverAutoSelectsVirtualAdaptersAndPrioritizesPhysicalGatewayOnMultiNicHost() {
        List<NetworkAdapterInfo> mixedVirtualAndSinglePhysical = List.of(
                new NetworkAdapterInfo("vboxnet0", "VirtualBox Host-Only Ethernet Adapter", "192.168.56.1",
                        (short) 24, true, false, false, false, false, false, false),
                new NetworkAdapterInfo("vmnet8", "VMware Virtual Ethernet Adapter for VMnet8", "192.168.200.1",
                        (short) 24, true, false, false, false, false, false, false),
                new NetworkAdapterInfo("docker0", "DockerNAT", "172.17.0.1",
                        (short) 16, true, false, false, false, false, false, false),
                new NetworkAdapterInfo("veth1", "vEthernet (WSL)", "172.25.16.1",
                        (short) 20, true, false, false, false, false, false, false),
                new NetworkAdapterInfo("hv1", "Hyper-V Virtual Ethernet Adapter", "172.20.0.1",
                        (short) 20, true, false, false, false, false, false, false),
                new NetworkAdapterInfo("eth3", "Broadcom NetXtreme Gigabit Ethernet", "10.0.5.42",
                        (short) 24, true, false, false, false, false, false, false)
        );

        IpSelectionResult physicalWin = NetworkUtils.selectBestAdapter(mixedVirtualAndSinglePhysical, null, null);
        assertEquals("10.0.5.42", physicalWin.selectedIp());
        assertEquals(1, physicalWin.physicalAdapters().size());

        // Wired NIC without gateway vs Wi-Fi NIC with Default Gateway -> selects NIC with Gateway
        List<NetworkAdapterInfo> twoPhysicalOneGateway = List.of(
                new NetworkAdapterInfo("eth0", "Ethernet Switch Port", "172.16.50.10",
                        (short) 24, true, false, false, false, false, false, true),
                new NetworkAdapterInfo("wlan0", "Qualcomm FastConnect Wi-Fi", "192.168.88.105",
                        (short) 24, true, false, false, false, false, false, true)
        );

        IpSelectionResult gatewayWins = NetworkUtils.selectBestAdapter(
                twoPhysicalOneGateway, "192.168.88.1", "192.168.88.105");
        assertEquals("192.168.88.105", gatewayWins.selectedIp());
        assertFalse(gatewayWins.ambiguousPhysicalChoice());
    }

    @Test
    void returnsNaAndClearMessageWhenNoSuitableAdapterExists() {
        List<NetworkAdapterInfo> disconnectedAndApipa = List.of(
                new NetworkAdapterInfo("eth0", "Ethernet", "169.254.10.20",
                        (short) 16, true, false, false, false, false, false, true),
                new NetworkAdapterInfo("lo", "Loopback", "127.0.0.1",
                        (short) 8, true, true, false, false, false, false, false),
                new NetworkAdapterInfo("wlan0", "Wi-Fi", "192.168.1.5",
                        (short) 24, false, false, false, false, false, false, true)
        );

        IpSelectionResult emptyResult = NetworkUtils.selectBestAdapter(disconnectedAndApipa, null, null);
        assertFalse(emptyResult.hasValidIp());
        assertEquals("N/A", emptyResult.selectedIp());
        assertNull(emptyResult.selectedAdapter());
        assertFalse(emptyResult.statusMessage().isBlank());

        List<NetworkAdapterInfo> virtualOnly = List.of(
                new NetworkAdapterInfo("eth2", "VirtualBox Host-Only Ethernet Adapter", "192.168.56.1",
                        (short) 24, true, false, false, false, false, false, false)
        );
        IpSelectionResult virtualOnlyResult = NetworkUtils.selectBestAdapter(virtualOnly, null, null);
        assertFalse(virtualOnlyResult.hasValidIp());
        assertEquals("N/A", virtualOnlyResult.selectedIp());
        assertNull(virtualOnlyResult.selectedAdapter());
        assertTrue(virtualOnlyResult.statusMessage().contains("vật lý"));
    }

    @Test
    void liveHostResolutionSkipsVirtualAdaptersWhenPhysicalAdapterIsPresent() {
        IpSelectionResult live = NetworkUtils.selectBestNetworkAdapter();
        assertNotNull(live);
        assertNotNull(live.statusMessage());

        if (!live.physicalAdapters().isEmpty()) {
            assertTrue(live.hasValidIp());
            assertNotNull(live.selectedAdapter());
            assertFalse(live.selectedAdapter().virtualAdapter());
            assertFalse(NetworkUtils.isVirtualAdapterName(
                    live.selectedAdapter().interfaceName(), live.selectedAdapter().displayName()));
        }
    }
}
