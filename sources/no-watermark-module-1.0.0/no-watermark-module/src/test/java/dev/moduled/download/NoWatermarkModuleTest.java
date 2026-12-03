package dev.moduled.download;

import static org.junit.Assert.*;

import dev.moduled.api.ConfigSnapshot;
import dev.moduled.api.HookApi;
import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.HostInfo;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.ModuleLogger;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class NoWatermarkModuleTest {
    @Test public void cleanDownloadTakesPriorityWithoutChangingTheVideoModel() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video();
        video.clean = new Url("https://cdn.example/clean.mp4?signature=secret");
        video.play = new Playback("https://cdn.example/play.mp4");
        assertSame(video.clean, f.call("getDownloadAddr", video).result());
        assertSame(video.stamped, video.getDownloadAddr());
        assertEquals(0, video.playReads);
        assertEquals(3, f.callbacks.size());
        assertEquals(4, f.lookups.size());
        assertFalse(f.logs.toString().contains("secret"));
    }

    @Test public void missingOrEmptyCleanAddressFallsBackToPlayback() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video();
        video.play = new Playback("https://cdn.example/playing.mp4");
        for (Url empty : new Url[]{null, new Url(), new Url((String) null), new Url("")}) {
            video.clean = empty;
            assertSame(video.play, f.call("getDownloadAddr", video).result());
        }
    }

    @Test public void failedCleanGetterStillTriesPlaybackAndFailedSourcesKeepNativeResult() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video();
        video.cleanFails = true;
        video.play = new Playback("https://cdn.example/playing.mp4");
        assertSame(video.play, f.call("getDownloadAddr", video).result());
        video.playFails = true;
        assertSame(video.stamped, f.call("getDownloadAddr", video).result());
        video.originalFails = true;
        assertTrue(f.call("getDownloadAddr", video).throwable() instanceof IllegalStateException);
    }

    @Test public void invalidOrUnsupportedAddressesAreNotSelected() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video();
        for (String invalid : new String[]{" ", "file:///sdcard/video.mp4", "content://video/1",
                "javascript:bad", "https://user:pass@cdn.example/v", "https:///missing-host", "bad"}) {
            video.clean = new Url(invalid);
            assertSame(invalid, video.stamped, f.call("getDownloadAddr", video).result());
        }
        video.clean = new Url("https://cdn.example/ok", null);
        assertSame(video.stamped, f.call("getDownloadAddr", video).result());
        video.clean = new Url("https://cdn.example/ok"); video.clean.urls = null;
        assertSame(video.stamped, f.call("getDownloadAddr", video).result());
    }

    @Test public void fallbackCanBeDisabledIndependently() throws Exception {
        Fixture f = new Fixture(); f.config = "playback_fallback=false"; f.load();
        Video video = new Video(); video.play = new Playback("https://cdn.example/play.mp4");
        assertSame(video.stamped, f.call("getDownloadAddr", video).result());
        assertEquals(0, video.playReads);
        video.clean = new Url("https://cdn.example/clean.mp4");
        assertSame(video.clean, f.call("getDownloadAddr", video).result());
    }

    @Test public void bothNativeSelectionPathsReplaceSuffixSceneSourceAndDisableOnlyLocalStamp() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video(); video.clean = new Url("https://cdn.example/clean.mp4");
        Aweme post = new Aweme(video);
        for (String method : List.of("LIZIZ", "LIZ")) {
            Selector selector = new Selector();
            if (method.equals("LIZIZ")) f.call(method, selector, post);
            else f.call(method, selector, post, true);
            assertSame(video.clean, selector.LIZ);
            assertFalse(selector.LIZJ);
            assertTrue(selector.LIZLLL);
            assertEquals("download", selector.LJ);
            assertTrue(selector.LIZIZ.matches("moduled_clean_[0-9a-f]{64}"));
            assertSame(video.stamped, video.getDownloadAddr());
        }
    }

    @Test public void playbackSelectionUsesSeparateStableCacheAndUrlChangesChangeTheKey() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video(); video.play = new Playback("https://cdn.example/1.mp4");
        Selector selector = new Selector(); Aweme post = new Aweme(video);
        f.call("LIZIZ", selector, post); String key = selector.LIZIZ;
        assertSame(video.play, selector.LIZ);
        f.call("LIZIZ", selector, post); assertEquals(key, selector.LIZIZ);
        video.play = new Playback("https://cdn.example/2.mp4");
        f.call("LIZIZ", selector, post); assertNotEquals(key, selector.LIZIZ);
    }

    @Test public void nonDownloadScenesAndMissingVideosKeepNativeSelection() throws Exception {
        Fixture f = new Fixture(); f.load();
        Video video = new Video(); video.clean = new Url("https://cdn.example/clean.mp4");
        for (String scene : new String[]{null, "share", "instagram", "Download"}) {
            Selector selector = new Selector(); selector.LJ = scene;
            f.call("LIZIZ", selector, new Aweme(video)); assertNative(selector);
        }
        for (Aweme post : new Aweme[]{null, new Aweme(null), new Aweme(new Video())}) {
            Selector selector = new Selector();
            f.call("LIZIZ", selector, post); assertNative(selector);
        }
    }

    @Test public void originalSelectionErrorsAreNotSwallowedAndCallbackFailuresDoNotEscape() throws Exception {
        Fixture f = new Fixture(); f.load();
        Selector selector = new Selector(); selector.fail = true;
        Video video = new Video(); video.clean = new Url("https://cdn.example/clean.mp4");
        HookParam result = f.call("LIZIZ", selector, new Aweme(video));
        assertTrue(result.throwable() instanceof IllegalStateException);
        assertSame(selector.stamped, selector.LIZ);
        selector.fail = false;
        Aweme broken = new Aweme(video); broken.fail = true;
        assertNull(f.call("LIZIZ", selector, broken).throwable());
        assertNull(f.call("LIZIZ", selector, broken).throwable());
        assertEquals(1, f.logs.stream().filter(s -> s.contains("could not be updated")).count());
        assertNative(selector);
    }

    @Test public void disabledAndAuxiliaryProcessInstallNothing() throws Exception {
        Fixture f = new Fixture(); f.config = "enabled=false"; f.load();
        assertTrue(f.callbacks.isEmpty()); assertTrue(f.lookups.isEmpty());
        f = new Fixture(); f.mainProcess = false; f.load();
        assertTrue(f.callbacks.isEmpty()); assertTrue(f.lookups.isEmpty());
    }

    @Test public void incompatibleVersionPackageAdapterBackendAndSignaturesFailBeforeHooks() {
        for (int variant = 0; variant < 6; variant++) {
            Fixture f = new Fixture();
            if (variant == 0) f.version++;
            if (variant == 1) f.packageName = "another.app";
            if (variant == 2) f.adapterSupported = false;
            if (variant == 3) f.available = false;
            if (variant == 4) f.missing = true;
            if (variant == 5) f.selector = IncompatibleSelector.class;
            assertThrows(Exception.class, f::load);
            assertTrue(f.callbacks.isEmpty());
        }
    }

    @Test public void partialHookFailuresRollBackInReverseOrderAndRetainedCallbacksAreInert() throws Exception {
        for (String failure : List.of("null", "rejected", "throw")) {
            Fixture f = new Fixture(); f.failure = failure;
            assertThrows(IllegalStateException.class, f::load);
            assertEquals(2, f.unhooked.size());
            assertEquals("LIZIZ", f.unhooked.get(0).getName());
            Video video = new Video(); video.clean = new Url("https://cdn.example/clean.mp4");
            assertSame(video.stamped, f.call("getDownloadAddr", video).result());
        }
    }

    @Test public void failedUnhooksAndReloadCannotReactivateOldCallbacks() throws Throwable {
        Fixture f = new Fixture(); f.load();
        HookCallback old = f.callback("getDownloadAddr"); f.brokenUnhooks = true;
        f.module.onUnload(); assertEquals(3, f.unhooked.size());
        f.module.onUnload(); assertEquals(3, f.unhooked.size());
        f.load();
        Video video = new Video(); video.clean = new Url("https://cdn.example/clean.mp4");
        HookParam previous = new HookParam(video, new Object[0]); previous.setResult(video.stamped);
        old.after(previous); assertSame(video.stamped, previous.result());
        assertSame(video.clean, f.call("getDownloadAddr", video).result());
    }

    @Test public void propertiesUseRealParsingSupportBomAndRejectTypos() throws Exception {
        DownloadConfig config = DownloadConfig.parse("\uFEFF# enabled=false\nenabled = TRUE\nplayback_fallback = false\n");
        assertTrue(config.enabled); assertFalse(config.playbackFallback);
        assertTrue(DownloadConfig.parse("").playbackFallback);
        assertThrows(IllegalArgumentException.class, () -> DownloadConfig.parse("enabled=treu"));
        assertThrows(IllegalArgumentException.class, () -> DownloadConfig.parse("playback_fallback=1"));
    }

    private static void assertNative(Selector selector) {
        assertSame(selector.stamped, selector.LIZ);
        assertEquals("native-cache", selector.LIZIZ); assertTrue(selector.LIZJ);
    }

    public static class Url {
        List<String> urls;
        Url(String... urls) { this.urls = Arrays.asList(urls); }
        public List<String> getUrlList() { return urls; }
    }
    public static class Playback extends Url { Playback(String... urls) { super(urls); } }
    public static class Video {
        final Url stamped = new Url("https://cdn.example/stamped.mp4");
        Url clean; Playback play; int playReads;
        boolean originalFails, cleanFails, playFails;
        public Url getDownloadAddr() {
            if (originalFails) throw new IllegalStateException("native failure"); return stamped;
        }
        public Url getDownloadNoWatermarkAddr() {
            if (cleanFails) throw new IllegalStateException("source unavailable"); return clean;
        }
        public Playback getPlayAddr() {
            playReads++; if (playFails) throw new IllegalStateException("source unavailable"); return play;
        }
    }
    public static class Aweme {
        final Video video; boolean fail;
        Aweme(Video video) { this.video = video; }
        public Video getVideo() { if (fail) throw new IllegalStateException("model unavailable"); return video; }
    }
    public static class Selector {
        final Url stamped = new Url("https://cdn.example/suffix-scene.mp4");
        public Url LIZ = stamped;
        public String LIZIZ = "native-cache";
        public boolean LIZJ = true;
        public boolean LIZLLL = true;
        public String LJ = "download";
        boolean fail;
        public void LIZIZ(Aweme post) { nativeSelection(); }
        public void LIZ(Aweme post, boolean flag) { nativeSelection(); }
        private void nativeSelection() {
            if (fail) throw new IllegalStateException("original selection failure");
            LIZ = stamped; LIZIZ = "native-cache"; LIZJ = true;
        }
    }
    public static class IncompatibleSelector extends Selector {
        public String LIZ;
    }

    private static final class Fixture implements HookApi {
        final NoWatermarkModule module = new NoWatermarkModule();
        final Map<Method, HookCallback> callbacks = new LinkedHashMap<>();
        final List<Method> unhooked = new ArrayList<>();
        final List<String> lookups = new ArrayList<>();
        final List<String> logs = new ArrayList<>();
        final ClassLoader loader = getClass().getClassLoader();
        String config = "", packageName = "com.zhiliaoapp.musically", failure;
        long version = DownloadAdapter.VERSION_CODE;
        boolean mainProcess = true, adapterSupported = true, available = true, missing, brokenUnhooks;
        Class<?> selector = Selector.class;

        void load() throws Exception {
            HostInfo host = (HostInfo) Proxy.newProxyInstance(loader, new Class<?>[]{HostInfo.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "packageName": return packageName;
                            case "versionCode": return version;
                            case "adapterSupported": return adapterSupported;
                            default: throw new AssertionError(method);
                        }
                    });
            ConfigSnapshot snapshot = (ConfigSnapshot) Proxy.newProxyInstance(loader,
                    new Class<?>[]{ConfigSnapshot.class}, (proxy, method, args) -> {
                        if (method.getName().equals("text")) return config;
                        throw new AssertionError(method);
                    });
            ModuleLogger log = new ModuleLogger() {
                @Override public void log(Level level, String message) { logs.add(message); }
                @Override public void log(Level level, String message, Throwable error) { logs.add(message); }
            };
            ModuleContext context = (ModuleContext) Proxy.newProxyInstance(loader,
                    new Class<?>[]{ModuleContext.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "isMainProcess": return mainProcess;
                            case "host": return host;
                            case "config": return snapshot;
                            case "hooks": return this;
                            case "hostClassLoader": return loader;
                            case "log": return log;
                            default: throw new AssertionError(method);
                        }
                    });
            module.onLoad(context);
        }

        @Override public boolean isAvailable() { return available; }
        @Override public String backendName() { return "test"; }
        @Override public Class<?> findClass(String name) { throw new AssertionError("Use host loader"); }
        @Override public Class<?> findClass(String name, ClassLoader loader) {
            assertSame(this.loader, loader); lookups.add(name);
            if (missing) return null;
            if (name.equals(DownloadAdapter.VIDEO)) return Video.class;
            if (name.equals(DownloadAdapter.URL)) return Url.class;
            if (name.equals(DownloadAdapter.AWEME)) return Aweme.class;
            if (name.equals(DownloadAdapter.SELECTOR)) return selector;
            throw new AssertionError(name);
        }
        @Override public HookResult hook(Member target, HookCallback callback) {
            Method method = (Method) target;
            if (method.getName().equals("LIZ") && failure != null) {
                if (failure.equals("null")) return null;
                if (failure.equals("throw")) throw new IllegalStateException("install failure");
                return HookResult.failed(HookResult.ERR_BACKEND_FAILURE, "install failure");
            }
            callbacks.put(method, callback);
            return HookResult.hooked(new HookHandle() {
                @Override public String targetDescription() { return method.toString(); }
                @Override public boolean unhook() {
                    unhooked.add(method);
                    if (brokenUnhooks) throw new IllegalStateException("unhook failure");
                    return true;
                }
            });
        }
        HookCallback callback(String name) {
            return callbacks.entrySet().stream().filter(e -> e.getKey().getName().equals(name))
                    .findFirst().orElseThrow().getValue();
        }
        HookParam call(String name, Object receiver, Object... args) {
            Method method = callbacks.keySet().stream().filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            HookParam param = new HookParam(receiver, args);
            try {
                callbacks.get(method).before(param);
                if (!param.returnsImmediately()) {
                    try { param.setResult(method.invoke(receiver, args)); }
                    catch (InvocationTargetException failure) { param.setThrowable(failure.getCause()); }
                    param.clearImmediateReturn();
                }
                callbacks.get(method).after(param);
                return param;
            } catch (Throwable failure) { throw new AssertionError(failure); }
        }
    }
}
