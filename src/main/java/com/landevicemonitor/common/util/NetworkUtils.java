package com.landevicemonitor.common.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import oshi.SystemInfo;

import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Network utility helpers independent of JavaFX UI classes.
 */
public final class NetworkUtils {

    private static final Logger log = LoggerFactory.getLogger(NetworkUtils.class);

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
    );

    private static final List<String> VIRTUAL_ADAPTER_KEYWORDS = List.of(
            "virtualbox",
            "vbox",
            "host-only",
            "vmware",
            "vmnet",
            "hyper-v",
            "vethernet",
            "wsl",
            "docker",
            "podman",
            "veth",
            "flannel",
            "cni0",
            "wi-fi direct",
            "wifi direct",
            "teredo",
            "isatap",
            "6to4",
            "tap-windows",
            "wintun",
            "wireguard",
            "openvpn",
            "tailscale",
            "zerotier",
            "hamachi",
            "radmin",
            "npcap",
            "loopback",
            "bluetooth",
            "virtual adapter",
            "virtual switch",
            "virtual ethernet",
            "virtual"
    );

    private static final List<String> VIRTUAL_NAME_PREFIXES = List.of(
            "docker", "br-", "veth", "vmnet", "vboxnet", "virbr", "tun", "tap", "utun", "wg", "lo"
    );

    private static final List<String> PHYSICAL_ADAPTER_KEYWORDS = List.of(
            "wi-fi",
            "wifi",
            "wireless",
            "802.11",
            "wlan",
            "ethernet",
            "gigabit",
            "intel",
            "realtek",
            "killer",
            "broadcom",
            "qualcomm",
            "atheros",
            "marvell",
            "lan",
            "pcie"
    );

    private NetworkUtils() {
    }

    /**
     * Resolves the local hostname safely without throwing on DNS misconfiguration.
     */
    public static String resolveLocalHostname() {
        try {
            String hostName = InetAddress.getLocalHost().getHostName();
            if (hostName != null && !hostName.isBlank()) {
                return hostName;
            }
        } catch (UnknownHostException ex) {
            log.warn("Unable to resolve local hostname: {}", ex.getMessage());
        }
        return "UNKNOWN-HOST";
    }

    /**
     * Resolves the best local IPv4 address for the Agent (prioritizing active physical NICs with IPv4 default gateway
     * and avoiding virtual adapters such as VirtualBox, VMware, Docker, WSL, and Hyper-V).
     *
     * @return a valid IPv4 string, or {@code "N/A"} when no suitable adapter is available
     */
    public static String resolveLocalIpHint() {
        return selectBestNetworkAdapter().selectedIp();
    }

    /**
     * Discovers active IPv4 adapters on the local host and automatically picks the best physical adapter
     * with an IPv4 Default Gateway.
     */
    public static IpSelectionResult selectBestNetworkAdapter() {
        String defaultGatewayIp = detectIpv4DefaultGateway();
        String routeLocalIp = detectOutboundRouteLocalIp(defaultGatewayIp);
        List<NetworkAdapterInfo> discovered = discoverActiveIpv4Adapters(defaultGatewayIp, routeLocalIp);
        return selectBestAdapter(discovered, defaultGatewayIp, routeLocalIp);
    }

    /**
     * Enumerates active, non-loopback network adapters with valid selectable IPv4 addresses.
     */
    public static List<NetworkAdapterInfo> discoverActiveIpv4Adapters(String defaultGatewayIp, String routeLocalIp) {
        List<NetworkAdapterInfo> results = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                boolean up;
                boolean loopback;
                boolean virtualSub;
                boolean pointToPoint;
                try {
                    up = nif.isUp();
                    loopback = nif.isLoopback();
                    virtualSub = nif.isVirtual();
                    pointToPoint = nif.isPointToPoint();
                } catch (SocketException ex) {
                    log.debug("Skipping network interface {}: {}", nif.getName(), ex.getMessage());
                    continue;
                }

                if (!up || loopback) {
                    continue;
                }

                String name = nif.getName() != null ? nif.getName() : "";
                String displayName = nif.getDisplayName() != null ? nif.getDisplayName() : name;
                boolean virtualAdapter = virtualSub || pointToPoint || isVirtualAdapterName(name, displayName);
                boolean physicalHint = !virtualAdapter && isPhysicalAdapterNameHint(name, displayName);

                List<InterfaceAddress> ifaceAddresses = nif.getInterfaceAddresses();
                boolean foundViaInterfaceAddresses = false;
                if (ifaceAddresses != null) {
                    for (InterfaceAddress ifAddr : ifaceAddresses) {
                        if (ifAddr == null) {
                            continue;
                        }
                        InetAddress addr = ifAddr.getAddress();
                        if (!(addr instanceof Inet4Address)) {
                            continue;
                        }
                        String ip = addr.getHostAddress();
                        if (!isValidSelectableIpv4(ip)) {
                            continue;
                        }
                        foundViaInterfaceAddresses = true;
                        short prefixLen = ifAddr.getNetworkPrefixLength();
                        boolean hasGateway = !virtualAdapter && (
                                (defaultGatewayIp != null && isSameSubnet(ip, prefixLen, defaultGatewayIp))
                                        || ip.equals(routeLocalIp)
                        );
                        results.add(new NetworkAdapterInfo(
                                name,
                                displayName,
                                ip,
                                prefixLen,
                                true,
                                false,
                                virtualSub,
                                pointToPoint,
                                hasGateway,
                                virtualAdapter,
                                physicalHint
                        ));
                    }
                }

                if (!foundViaInterfaceAddresses) {
                    Enumeration<InetAddress> addrs = nif.getInetAddresses();
                    while (addrs != null && addrs.hasMoreElements()) {
                        InetAddress addr = addrs.nextElement();
                        if (!(addr instanceof Inet4Address)) {
                            continue;
                        }
                        String ip = addr.getHostAddress();
                        if (!isValidSelectableIpv4(ip)) {
                            continue;
                        }
                        boolean hasGateway = !virtualAdapter && ip.equals(routeLocalIp);
                        results.add(new NetworkAdapterInfo(
                                name,
                                displayName,
                                ip,
                                (short) -1,
                                true,
                                false,
                                virtualSub,
                                pointToPoint,
                                hasGateway,
                                virtualAdapter,
                                physicalHint
                        ));
                    }
                }
            }
        } catch (SocketException ex) {
            log.warn("Unable to enumerate network interfaces: {}", ex.getMessage());
        }
        return results;
    }

    /**
     * Pure deterministic automatic selection logic over a list of candidate adapters.
     */
    public static IpSelectionResult selectBestAdapter(
            List<NetworkAdapterInfo> rawCandidates,
            String defaultGatewayIp,
            String routeLocalIp
    ) {
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return new IpSelectionResult(
                    null,
                    "N/A",
                    List.of(),
                    List.of(),
                    false,
                    true,
                    "Không tìm thấy card mạng IPv4 nào đang hoạt động."
            );
        }

        Map<String, NetworkAdapterInfo> deduplicated = new LinkedHashMap<>();
        for (NetworkAdapterInfo raw : rawCandidates) {
            if (raw == null || !raw.isEligible()) {
                continue;
            }
            boolean virtual = raw.virtualAdapter()
                    || raw.virtualSubInterface()
                    || raw.pointToPoint()
                    || isVirtualAdapterName(raw.interfaceName(), raw.displayName());
            boolean physicalHint = !virtual
                    && (raw.physicalHint() || isPhysicalAdapterNameHint(raw.interfaceName(), raw.displayName()));
            boolean hasGateway = !virtual && (
                    raw.hasDefaultGateway()
                            || (defaultGatewayIp != null && isSameSubnet(raw.ipv4Address(), raw.networkPrefixLength(), defaultGatewayIp))
                            || (routeLocalIp != null && routeLocalIp.equals(raw.ipv4Address()))
            );
            NetworkAdapterInfo normalized = new NetworkAdapterInfo(
                    raw.interfaceName() != null ? raw.interfaceName() : "",
                    raw.displayName() != null ? raw.displayName() : "",
                    raw.ipv4Address().trim(),
                    raw.networkPrefixLength(),
                    true,
                    false,
                    raw.virtualSubInterface(),
                    raw.pointToPoint(),
                    hasGateway,
                    virtual,
                    physicalHint
            );
            String dedupKey = normalized.interfaceName() + "|" + normalized.ipv4Address();
            deduplicated.putIfAbsent(dedupKey, normalized);
        }

        List<NetworkAdapterInfo> sortedCandidates = new ArrayList<>(deduplicated.values());
        if (sortedCandidates.isEmpty()) {
            return new IpSelectionResult(
                    null,
                    "N/A",
                    List.of(),
                    List.of(),
                    false,
                    true,
                    "Không tìm thấy card mạng IPv4 hợp lệ (đã loại bỏ loopback, card ngừng hoạt động và địa chỉ 169.254.x.x)."
            );
        }

        sortedCandidates.sort(Comparator
                .comparingInt((NetworkAdapterInfo a) -> scoreAdapter(a, routeLocalIp))
                .reversed()
                .thenComparing(a -> a.displayName() != null ? a.displayName() : "")
                .thenComparing(a -> a.interfaceName() != null ? a.interfaceName() : "")
                .thenComparing(NetworkAdapterInfo::ipv4Address));

        List<NetworkAdapterInfo> physicalAdapters = sortedCandidates.stream()
                .filter(a -> !a.virtualAdapter())
                .toList();

        if (physicalAdapters.isEmpty()) {
            return new IpSelectionResult(
                    null,
                    "N/A",
                    sortedCandidates,
                    List.of(),
                    false,
                    true,
                    "Không tìm thấy card mạng vật lý IPv4 phù hợp (đã loại bỏ card ảo/loopback/ngắt kết nối). "
                            + "Vui lòng kiểm tra kết nối Wi-Fi hoặc Ethernet."
            );
        }

        NetworkAdapterInfo chosen = physicalAdapters.get(0);
        if (physicalAdapters.size() == 1) {
            return new IpSelectionResult(
                    chosen,
                    chosen.ipv4Address(),
                    sortedCandidates,
                    physicalAdapters,
                    false,
                    true,
                    chosen.hasDefaultGateway()
                            ? "Đang sử dụng card mạng vật lý có Default Gateway."
                            : "Đang sử dụng card mạng vật lý đang hoạt động."
            );
        }

        long gatewayCount = physicalAdapters.stream()
                .filter(NetworkAdapterInfo::hasDefaultGateway)
                .count();
        boolean ambiguous = gatewayCount != 1;
        String message = ambiguous
                ? "Phát hiện " + physicalAdapters.size()
                + " card mạng vật lý; tự động ưu tiên card đang có tuyến mạng mặc định."
                : "Đang sử dụng card mạng vật lý có Default Gateway.";

        return new IpSelectionResult(
                chosen,
                chosen.ipv4Address(),
                sortedCandidates,
                physicalAdapters,
                ambiguous,
                true,
                message
        );
    }

    private static int scoreAdapter(NetworkAdapterInfo adapter, String routeLocalIp) {
        int score = 0;
        if (!adapter.virtualAdapter()) {
            score += 10_000;
        }
        if (adapter.hasDefaultGateway()) {
            score += 5_000;
        }
        if (routeLocalIp != null && routeLocalIp.equals(adapter.ipv4Address())) {
            score += 1_000;
        }
        if (isPrivateLanIpv4(adapter.ipv4Address())) {
            score += 500;
        }
        if (adapter.physicalHint()) {
            score += 200;
        }
        return score;
    }

    public static boolean isVirtualAdapterName(String interfaceName, String displayName) {
        String nameLower = interfaceName != null ? interfaceName.trim().toLowerCase(Locale.ROOT) : "";
        String displayLower = displayName != null ? displayName.trim().toLowerCase(Locale.ROOT) : "";

        for (String prefix : VIRTUAL_NAME_PREFIXES) {
            if (nameLower.startsWith(prefix)) {
                return true;
            }
        }
        String combined = nameLower + " " + displayLower;
        for (String keyword : VIRTUAL_ADAPTER_KEYWORDS) {
            if (combined.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPhysicalAdapterNameHint(String interfaceName, String displayName) {
        String combined = ((interfaceName != null ? interfaceName : "") + " "
                + (displayName != null ? displayName : "")).toLowerCase(Locale.ROOT);
        for (String keyword : PHYSICAL_ADAPTER_KEYWORDS) {
            if (combined.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether {@code ip} is a valid IPv4 literal suitable for LAN Agent reporting
     * (rejects blank, malformed, loopback 127.x.x.x, wildcard 0.0.0.0, multicast, and APIPA 169.254.x.x).
     */
    public static boolean isValidSelectableIpv4(String ip) {
        if (ip == null) {
            return false;
        }
        String trimmed = ip.trim();
        if (!IPV4_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(trimmed);
            if (!(addr instanceof Inet4Address)) {
                return false;
            }
            return !addr.isLoopbackAddress()
                    && !addr.isAnyLocalAddress()
                    && !addr.isMulticastAddress()
                    && !addr.isLinkLocalAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    /**
     * Validates syntactic IPv4 format (including loopback when Server tests run on localhost).
     */
    public static boolean isValidIpv4Syntax(String ip) {
        return ip != null && IPV4_PATTERN.matcher(ip.trim()).matches();
    }

    public static boolean isPrivateLanIpv4(String ip) {
        if (!isValidSelectableIpv4(ip)) {
            return false;
        }
        try {
            return InetAddress.getByName(ip.trim()).isSiteLocalAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    public static boolean isSameSubnet(String ipA, short prefixLength, String ipB) {
        if (prefixLength <= 0 || prefixLength > 32
                || !isValidIpv4Syntax(ipA) || !isValidIpv4Syntax(ipB)) {
            return false;
        }
        int a = ipv4ToInt(ipA);
        int b = ipv4ToInt(ipB);
        int mask = prefixLength == 32 ? -1 : (-1 << (32 - prefixLength));
        return (a & mask) == (b & mask);
    }

    private static int ipv4ToInt(String ip) {
        String[] parts = ip.trim().split("\\.");
        return (Integer.parseInt(parts[0]) << 24)
                | (Integer.parseInt(parts[1]) << 16)
                | (Integer.parseInt(parts[2]) << 8)
                | Integer.parseInt(parts[3]);
    }

    /**
     * Best-effort lookup of the host's IPv4 Default Gateway via OSHI.
     */
    public static String detectIpv4DefaultGateway() {
        try {
            String gw = new SystemInfo().getOperatingSystem().getNetworkParams().getIpv4DefaultGateway();
            if (isValidSelectableIpv4(gw)) {
                return gw.trim();
            }
        } catch (Throwable ex) {
            log.debug("Unable to read IPv4 default gateway via OSHI: {}", ex.getMessage());
        }
        return null;
    }

    /**
     * Queries the OS routing table without sending any network packets using an unconnected-payload UDP connect.
     */
    public static String detectOutboundRouteLocalIp(String defaultGatewayIp) {
        String[] probes = isValidSelectableIpv4(defaultGatewayIp)
                ? new String[]{defaultGatewayIp.trim(), "8.8.8.8"}
                : new String[]{"8.8.8.8", "1.1.1.1"};

        for (String target : probes) {
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName(target), 53);
                InetAddress local = socket.getLocalAddress();
                if (local instanceof Inet4Address) {
                    String candidate = local.getHostAddress();
                    if (isValidSelectableIpv4(candidate)) {
                        return candidate;
                    }
                }
            } catch (Exception ex) {
                log.debug("Route probe toward {} did not resolve a local IPv4: {}", target, ex.getMessage());
            }
        }
        return null;
    }

    /**
     * Shortens an identifier for compact UI display while keeping prefix/suffix recognizable.
     */
    public static String shortenId(String id) {
        if (id == null || id.length() <= 12) {
            return id != null ? id : "N/A";
        }
        return id.substring(0, 8) + "..." + id.substring(id.length() - 4);
    }
}
