package dev.moduled.download;

import java.io.IOException;
import java.io.StringReader;
import java.util.Properties;

final class DownloadConfig {
    final boolean enabled;
    final boolean playbackFallback;

    private DownloadConfig(boolean enabled, boolean playbackFallback) {
        this.enabled = enabled;
        this.playbackFallback = playbackFallback;
    }

    static DownloadConfig parse(String text) throws IOException {
        Properties properties = new Properties();
        if (text != null && text.startsWith("\uFEFF")) text = text.substring(1);
        properties.load(new StringReader(text == null ? "" : text));
        return new DownloadConfig(flag(properties, "enabled"), flag(properties, "playback_fallback"));
    }

    private static boolean flag(Properties properties, String key) {
        String value = properties.getProperty(key, "true").trim();
        if (value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("Expected true or false for " + key);
    }
}
