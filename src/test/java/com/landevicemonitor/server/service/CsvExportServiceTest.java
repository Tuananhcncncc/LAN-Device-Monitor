package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvExportServiceTest {

    @TempDir
    Path tempDir;

    private final CsvExportService csvService = new CsvExportService();

    @Test
    void escapesCommasQuotesNewlinesAndVietnameseCorrectly() {
        assertEquals("plain", CsvExportService.escapeField("plain"));
        assertEquals("\"hello, world\"", CsvExportService.escapeField("hello, world"));
        assertEquals("\"say \"\"hi\"\"\"", CsvExportService.escapeField("say \"hi\""));
        assertEquals("\"line1\nline2\"", CsvExportService.escapeField("line1\nline2"));
        assertEquals("\"Máy chủ, \"\"Phòng 01\"\"\"", CsvExportService.escapeField("Máy chủ, \"Phòng 01\""));
        assertEquals("", CsvExportService.escapeField(null));
    }

    @Test
    void exportsDevicesEventsAndMetricsWithUtf8BomAndMissingMetricsAsNa() throws Exception {
        Instant t0 = Instant.parse("2026-12-05T04:00:00Z");

        Path devicesCsv = tempDir.resolve("devices.csv");
        Device dev = new Device(
                "agent-csv-1", "PC-01", "Phòng Lab, \"Máy 1\"", "Windows 11", "192.168.1.50",
                DeviceStatus.OFFLINE, t0, t0, t0.plusSeconds(20), "1.0.0", t0, t0.plusSeconds(20),
                null, null, null, null, null, "Không nhận heartbeat\nquá thời hạn"
        );
        assertEquals(1, csvService.exportDevices(devicesCsv, List.of(dev)));
        assertHasUtf8Bom(devicesCsv);
        String devContent = readWithoutBom(devicesCsv);
        assertTrue(devContent.contains("\"Phòng Lab, \"\"Máy 1\"\"\""));
        assertTrue(devContent.contains("N/A"));
        assertTrue(devContent.contains("\"Không nhận heartbeat\nquá thời hạn\""));

        Path eventsCsv = tempDir.resolve("events.csv");
        MonitorEvent ev = new MonitorEvent(
                10L, "agent-csv-1", "Phòng Lab, \"Máy 1\"", EventType.DEVICE_OFFLINE,
                "Quá thời hạn, kiểm tra kết nối", t0, EventSeverity.WARNING
        );
        assertEquals(1, csvService.exportEvents(eventsCsv, List.of(ev)));
        assertHasUtf8Bom(eventsCsv);
        String evContent = readWithoutBom(eventsCsv);
        assertTrue(evContent.contains("DEVICE_OFFLINE"));
        assertTrue(evContent.contains("\"Quá thời hạn, kiểm tra kết nối\""));

        Path metricsCsv = tempDir.resolve("metrics.csv");
        MetricSample s1 = new MetricSample(1L, "agent-csv-1", t0, 24.5, 4096L, 8192L, 50.0);
        MetricSample s2 = new MetricSample(2L, "agent-csv-1", t0.plusSeconds(30), null, null, null, null);
        assertEquals(2, csvService.exportMetrics(
                metricsCsv, List.of(s1, s2), Map.of("agent-csv-1", "Phòng Lab 1")));
        assertHasUtf8Bom(metricsCsv);
        String metContent = readWithoutBom(metricsCsv);
        assertTrue(metContent.contains("24.5%"));
        assertTrue(metContent.contains("Phòng Lab 1"));
        assertTrue(metContent.contains("N/A"));
    }

    @Test
    void throwsIoExceptionWhenTargetIsUnwritableDirectory() {
        assertThrows(IOException.class, () -> csvService.exportDevices(tempDir, List.of()));
    }

    private static void assertHasUtf8Bom(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        assertTrue(bytes.length >= 3);
        assertEquals((byte) 0xEF, bytes[0]);
        assertEquals((byte) 0xBB, bytes[1]);
        assertEquals((byte) 0xBF, bytes[2]);
    }

    private static String readWithoutBom(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
    }
}
