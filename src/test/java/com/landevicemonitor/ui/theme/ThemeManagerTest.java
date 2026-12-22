package com.landevicemonitor.ui.theme;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThemeManagerTest {

    @Test
    void sharedThemeStylesheetIsAvailableOnClasspath() {
        String url = ThemeManager.getThemeStylesheetUrl();
        assertNotNull(url, "Shared theme.css resource must be present on classpath");
        assertTrue(url.endsWith("/css/theme.css"));
    }
}
