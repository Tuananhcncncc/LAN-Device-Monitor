package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.MetricFormatUtils;
import com.landevicemonitor.common.util.TimeFormatUtils;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Exports devices, event history, and metric samples to UTF-8 BOM CSV files compatible with Microsoft Excel.
 */
public final class CsvExportService {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final DateTimeFormatter FILE_TS_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.systemDefault());

    public static String defaultFileName(String prefix) {
        return prefix + "_" + FILE_TS_FORMATTER.format(Instant.now()) + ".csv";
    }

    public int exportDevices(Path outputPath, List<Device> devices) throws IOException {
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        List<Device> rows = devices != null ? devices : List.of();

        try (BufferedWriter writer = openUtf8BomWriter(outputPath)) {
            writeRow(writer, List.of(
                    "Status", "Hostname", "Alias", "Observed IP", "OS", "Agent Version",
                    "CPU%", "RAM%", "RAM Used (Bytes)", "RAM Total (Bytes)",
                    "First Seen", "Last Heartbeat", "Last Disconnect", "Status Note", "Agent ID"
            ));
            for (Device d : rows) {
                writeRow(writer, List.of(
                        d.status().name(),
                        nonNull(d.hostname()),
                        nonNull(d.alias()),
                        d.lastIp() != null ? d.lastIp() : "N/A",
                        d.osName() != null ? d.osName() : "N/A",
                        d.agentVersion() != null ? d.agentVersion() : "N/A",
                        MetricFormatUtils.formatPercent(d.latestCpuPercent()),
                        MetricFormatUtils.formatPercent(d.latestRamPercent()),
                        d.latestRamUsedBytes() != null ? String.valueOf(d.latestRamUsedBytes()) : "N/A",
                        d.latestRamTotalBytes() != null ? String.valueOf(d.latestRamTotalBytes()) : "N/A",
                        TimeFormatUtils.formatLocal(d.firstSeen()),
                        TimeFormatUtils.formatLocal(d.lastSeen()),
                        TimeFormatUtils.formatLocal(d.lastDisconnect()),
                        d.statusReason() != null ? d.statusReason() : "",
                        d.agentId()
                ));
            }
        }
        return rows.size();
    }

    public int exportEvents(Path outputPath, List<MonitorEvent> events) throws IOException {
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        List<MonitorEvent> rows = events != null ? events : List.of();

        try (BufferedWriter writer = openUtf8BomWriter(outputPath)) {
            writeRow(writer, List.of(
                    "Event ID", "Event Time", "Severity", "Device", "Event Type", "Message"
            ));
            for (MonitorEvent ev : rows) {
                writeRow(writer, List.of(
                        ev.id() != null ? String.valueOf(ev.id()) : "",
                        TimeFormatUtils.formatLocal(ev.eventTime()),
                        ev.severity().name(),
                        nonNull(ev.deviceLabel()),
                        ev.eventType().name(),
                        nonNull(ev.message())
                ));
            }
        }
        return rows.size();
    }

    public int exportMetrics(
            Path outputPath,
            List<MetricSample> samples,
            Map<String, String> deviceNamesByAgentId
    ) throws IOException {
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        List<MetricSample> rows = samples != null ? samples : List.of();
        Map<String, String> names = deviceNamesByAgentId != null ? deviceNamesByAgentId : Map.of();

        try (BufferedWriter writer = openUtf8BomWriter(outputPath)) {
            writeRow(writer, List.of(
                    "Sample ID", "Sample Time", "Device", "Agent ID",
                    "CPU%", "RAM%", "RAM Used (Bytes)", "RAM Total (Bytes)"
            ));
            for (MetricSample s : rows) {
                String deviceName = names.getOrDefault(s.agentId(), s.agentId());
                writeRow(writer, List.of(
                        s.id() != null ? String.valueOf(s.id()) : "",
                        TimeFormatUtils.formatLocal(s.sampleTime()),
                        deviceName,
                        s.agentId(),
                        MetricFormatUtils.formatPercent(s.cpuPercent()),
                        MetricFormatUtils.formatPercent(s.ramPercent()),
                        s.ramUsedBytes() != null ? String.valueOf(s.ramUsedBytes()) : "N/A",
                        s.ramTotalBytes() != null ? String.valueOf(s.ramTotalBytes()) : "N/A"
                ));
            }
        }
        return rows.size();
    }

    /**
     * Escapes a single CSV field according to RFC 4180 (quotes commas, double-quotes, CR, and LF).
     */
    public static String escapeField(String raw) {
        if (raw == null) {
            return "";
        }
        boolean needsQuotes = raw.indexOf(',') >= 0
                || raw.indexOf('"') >= 0
                || raw.indexOf('\n') >= 0
                || raw.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return raw;
        }
        StringBuilder sb = new StringBuilder(raw.length() + 4);
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '"') {
                sb.append("\"\"");
            } else {
                sb.append(ch);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static BufferedWriter openUtf8BomWriter(Path outputPath) throws IOException {
        Path parent = outputPath.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        OutputStream out = Files.newOutputStream(outputPath);
        out.write(UTF8_BOM);
        return new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
    }

    private static void writeRow(BufferedWriter writer, List<String> fields) throws IOException {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write(escapeField(fields.get(i)));
        }
        writer.write("\r\n");
    }

    private static String nonNull(String value) {
        return value != null ? value : "";
    }
}
