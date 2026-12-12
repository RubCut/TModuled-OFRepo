package dev.moduled.download;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/** Stable model API plus selectors whose member roles were confirmed in host DEX. */
final class DownloadAdapter {
    static final String VIDEO = "com.ss.android.ugc.aweme.feed.model.Video";
    static final String URL = "com.ss.android.ugc.aweme.base.model.UrlModel";
    static final String AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme";
    final Method download;
    private final Method clean;
    private final Method playback;
    private final Method playbackH264;
    private final Method getVideo;
    private final Method getUrls;
    private final Class<?> videoType;
    private final Class<?> urlType;
    private final Class<?> awemeType;
    private final boolean playbackFallback;

    DownloadAdapter(Class<?> video, Class<?> url, Class<?> aweme,
                    boolean playbackFallback) throws ReflectiveOperationException {
        videoType = video;
        urlType = url;
        awemeType = aweme;
        this.playbackFallback = playbackFallback;
        download = instanceMethod(video, "getDownloadAddr", url);
        clean = optionalMethod(video, "getDownloadNoWatermarkAddr", url);
        playback = optionalMethod(video, "getPlayAddr", url);
        playbackH264 = optionalMethod(video, "getPlayAddrH264", url);
        if (clean == null && (!playbackFallback || (playback == null && playbackH264 == null))) {
            throw new NoSuchMethodException("No compatible clean or playback video source");
        }
        getVideo = instanceMethod(aweme, "getVideo", video);
        getUrls = instanceMethod(url, "getUrlList", List.class);
    }

    private static Method optionalMethod(Class<?> type, String name, Class<?> result) {
        try { return instanceMethod(type, name, result); }
        catch (NoSuchMethodException missing) { return null; }
    }

    /** Same source priority as MargyT Download.java, reimplemented using host reflection. */
    Object cleanSource(Object video) {
        if (!videoType.isInstance(video)) return null;
        Object source = readSource(clean, video);
        if (source != null || !playbackFallback) return source;
        source = readSource(playback, video);
        return source != null ? source : readSource(playbackH264, video);
    }

    private Object readSource(Method getter, Object video) {
        if (getter == null) return null;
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

    Selection selection(Class<?> type, DownloadTargetDiscovery.Spec spec) throws ReflectiveOperationException {
        return new Selection(type, spec);
    }

    /** Covers misc/suffix-scene URLs that bypass Video.getDownloadAddr entirely. */
    final class Selection {
        final List<Method> methods = new ArrayList<>();
        private final Field address, cacheKey, localWatermark, scene;

        Selection(Class<?> type, DownloadTargetDiscovery.Spec spec) throws ReflectiveOperationException {
            for (java.util.Map.Entry<String, Boolean> entry : spec.methods.entrySet()) {
                String name = entry.getKey();
                if (entry.getValue()) name = name.substring(0, name.length() - 2);
                methods.add(entry.getValue()
                        ? instanceMethod(type, name, void.class, awemeType, boolean.class)
                        : instanceMethod(type, name, void.class, awemeType));
            }
            if (methods.isEmpty()) throw new NoSuchMethodException("Empty download selector");
            address = mutableField(type, spec.address, urlType);
            cacheKey = mutableField(type, spec.cache, String.class);
            localWatermark = mutableField(type, spec.watermark, boolean.class);
            scene = mutableField(type, spec.scene, String.class);
        }

        boolean replaceSelection(Object selector, Object aweme) throws ReflectiveOperationException {
            if (selector == null || !awemeType.isInstance(aweme)
                    || !"download".equals(scene.get(selector))) return false;
            Object source = cleanSource(getVideo.invoke(aweme));
            if (source == null) return false;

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
            return true;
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
        Method method;
        try { method = type.getDeclaredMethod(name, arguments); }
        catch (NoSuchMethodException inherited) { method = type.getMethod(name, arguments); }
        if (Modifier.isStatic(method.getModifiers()) || Modifier.isAbstract(method.getModifiers())
                || Modifier.isNative(method.getModifiers())
                || !result.isAssignableFrom(method.getReturnType())) {
            throw new NoSuchMethodException("Incompatible download method: " + name);
        }
        method.setAccessible(true);
        return method;
    }

    private static Field mutableField(Class<?> type, String name, Class<?> expected)
            throws NoSuchFieldException {
        Field field;
        try { field = type.getDeclaredField(name); }
        catch (NoSuchFieldException inherited) { field = type.getField(name); }
        if (field.getType() != expected || Modifier.isStatic(field.getModifiers())
                || Modifier.isFinal(field.getModifiers())) {
            throw new NoSuchFieldException("Incompatible download field: " + name);
        }
        field.setAccessible(true);
        return field;
    }
}
