package com.landevicemonitor.ui.theme;

import com.landevicemonitor.common.util.AppConstants;
import javafx.scene.Scene;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.util.Objects;

/**
 * Applies the shared JavaFX CSS stylesheet to application scenes.
 */
public final class ThemeManager {

    private static final Logger log = LoggerFactory.getLogger(ThemeManager.class);

    private ThemeManager() {
    }

    /**
     * Returns the classpath URL string for the shared theme stylesheet, or {@code null} if missing.
     */
    public static String getThemeStylesheetUrl() {
        URL resource = ThemeManager.class.getResource(AppConstants.THEME_CSS_PATH);
        return resource != null ? resource.toExternalForm() : null;
    }

    /**
     * Attaches the shared JavaFX CSS theme to the given scene.
     */
    public static void applyTheme(Scene scene) {
        Objects.requireNonNull(scene, "scene must not be null");
        String stylesheetUrl = getThemeStylesheetUrl();
        if (stylesheetUrl == null) {
            log.warn("Shared CSS theme not found at {}", AppConstants.THEME_CSS_PATH);
            return;
        }
        if (!scene.getStylesheets().contains(stylesheetUrl)) {
            scene.getStylesheets().add(stylesheetUrl);
        }
    }
}
