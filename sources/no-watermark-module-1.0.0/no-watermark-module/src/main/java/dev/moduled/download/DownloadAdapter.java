package dev.moduled.download;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** Host adapter checked against TikTok 48.0.4, not a version-independent ABI. */
final class DownloadAdapter {
    static final String VIDEO = "com.ss.android.ugc.aweme.feed.model.Video";
    static final String URL = "com.ss.android.ugc.aweme.base.model.UrlModel";
    static final String AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme";
    static final String SELECTOR = "X.18KI";
    static final long VERSION_CODE = 2024800040L;

    final Method download;
    final Method selectDownload;
    final Method selectPlayback;
    private final Method clean;
    private final Method playback;
    private final Method getVideo;
    private final Method getUrls;
    private final Field address;
    private final Field cacheKey;
    private final Field localWatermark;
    private final Field scene;
    private final Class<?> videoType;
    private final Class<?> urlType;
    private final Class<?> awemeType;
    private final boolean playbackFallback;

    DownloadAdapter(Class<?> video, Class<?> url, Class<?> aweme, Class<?> selector,
                    boolean playbackFallback) throws ReflectiveOperationException {
        videoType = video;
        urlType = url;
        awemeType = aweme;
        this.playbackFallback = playbackFallback;
        download = instanceMethod(video, "getDownloadAddr", url);
        clean = instanceMethod(video, "getDownloadNoWatermarkAddr", url);
        playback = instanceMethod(video, "getPlayAddr", url);
        getVideo = instanceMethod(aweme, "getVideo", video);
        getUrls = instanceMethod(url, "getUrlList", List.class);
        selectDownload = instanceMethod(selector, "LIZIZ", void.class, aweme);
        selectPlayback = instanceMethod(selector, "LIZ", void.class, aweme, boolean.class);
        address = mutableField(selector, "LIZ", url);
        cacheKey = mutableField(selector, "LIZIZ", String.class);
        localWatermark = mutableField(selector, "LIZJ", boolean.class);
        scene = mutableField(selector, "LJ", String.class);
        mutableField(selector, "LIZLLL", boolean.class);
    }

    /** Same source priority as MargyT Download.java, reimplemented using host reflection. */
    Object cleanSource(Object video) {
        if (!videoType.isInstance(video)) return null;
        Object source = readSource(clean, video);
        return source != null || !playbackFallback ? source : readSource(playback, video);
    }

    private Object readSource(Method getter, Object video) {
        try {
            Object candidate = getter.invoke(video);
            return usable(candidate) ? candidate : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private boolean usable(Object candidate) throws ReflectiveOperationException {
        if (!urlType.isInstance(candidate)) return false;
        Object value = getUrls.invoke(candidate);
        if (!(value instanceof List<?>)) return false;
        List<?> urls = (List<?>) value;
        if (urls.isEmpty() || urls.size() > 64) return false;
        for (Object url : urls) {
            if (!(url instanceof String) || !networkUrl((String) url)) return false;
        }
        return true;
    }

    private static boolean networkUrl(String text) {
        if (text.isEmpty() || text.length() > 16384) return false;
        try {
            URI uri = new URI(text);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null;
        } catch (URISyntaxException badAddress) {
            return false;
        }
    }

    /** Covers misc/suffix-scene URLs that bypass Video.getDownloadAddr entirely. */
    void replaceSelection(Object selector, Object aweme) throws ReflectiveOperationException {
        if (selector == null || !awemeType.isInstance(aweme)
                || !"download".equals(scene.get(selector))) return;
        Object source = cleanSource(getVideo.invoke(aweme));
        if (source == null) return;

        // Compute everything first; a separate key prevents reuse of a stamped native cache.
        String key = sourceKey(source);
        Object previousAddress = address.get(selector);
        Object previousKey = cacheKey.get(selector);
        boolean previousWatermark = localWatermark.getBoolean(selector);
        try {
            address.set(selector, source);
            cacheKey.set(selector, key);
            localWatermark.setBoolean(selector, false);
        } catch (IllegalAccessException | RuntimeException failure) {
            address.set(selector, previousAddress);
            cacheKey.set(selector, previousKey);
            localWatermark.setBoolean(selector, previousWatermark);
            throw failure;
        }
    }

    private String sourceKey(Object source) throws ReflectiveOperationException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object url : (List<?>) getUrls.invoke(source)) {
                digest.update(((String) url).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            StringBuilder key = new StringBuilder("moduled_clean_");
            for (byte value : digest.digest()) {
                key.append(Character.forDigit((value >>> 4) & 15, 16));
                key.append(Character.forDigit(value & 15, 16));
            }
            return key.toString();
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private static Method instanceMethod(Class<?> type, String name, Class<?> result,
                                         Class<?>... arguments) throws NoSuchMethodException {
        Method method = type.getMethod(name, arguments);
        if (Modifier.isStatic(method.getModifiers()) || Modifier.isAbstract(method.getModifiers())
                || !result.isAssignableFrom(method.getReturnType())) {
            throw new NoSuchMethodException("Incompatible download method: " + name);
        }
        return method;
    }

    private static Field mutableField(Class<?> type, String name, Class<?> expected)
            throws NoSuchFieldException {
        Field field = type.getField(name);
        if (field.getType() != expected || Modifier.isStatic(field.getModifiers())
                || Modifier.isFinal(field.getModifiers())) {
            throw new NoSuchFieldException("Incompatible download field: " + name);
        }
        return field;
    }
}
