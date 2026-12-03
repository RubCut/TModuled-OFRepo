package dev.moduled.hashtags;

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

public class UnlimitedHashtagsModuleTest {
    @Test public void exactHashtagFlagIsFalseThroughEverySupportedBooleanOverload() throws Exception {
        Fixture f = new Fixture(); f.load();
        assertEquals(4, f.callbacks.size());
        ReaderFixture reader = new ReaderFixture();
        for (Method method : f.callbacks.keySet()) {
            Object[] args = arguments(method, UnlimitedHashtagsModule.FLAG);
            HookParam result = f.call(method, reader, args);
            assertEquals(Boolean.FALSE, result.result());
            assertNull(result.throwable());
            assertArrayEquals(args, result.args());
        }
        assertEquals(0, reader.calls);
        assertEquals(1, f.logs.stream().filter(s -> s.startsWith("Hashtag limit flag read:")).count());
    }

    @Test public void otherFlagsAndNearMatchesKeepOriginalResultsAndArguments() throws Exception {
        Fixture f = new Fixture(); f.load(); ReaderFixture reader = new ReaderFixture();
        for (String key : new String[]{null, "", "studio_publish_hashtag_max_limit",
                "studio_publish_limit_hashtag_switch_extra", "STUDIO_PUBLISH_LIMIT_HASHTAG_SWITCH",
                "profile_bg_in_allow_list", "studio_publish_limit_hashtag_switch "}) {
            for (Method method : f.callbacks.keySet()) {
                Object[] args = arguments(method, key);
                HookParam result = f.call(method, reader, args);
                assertEquals(Boolean.TRUE, result.result()); assertArrayEquals(args, result.args());
            }
        }
        assertEquals(21, reader.calls);
        assertTrue(f.logs.stream().noneMatch(s -> s.startsWith("Hashtag limit flag read:")));
    }

    @Test public void originalExceptionsForUnrelatedKeysArePreserved() throws Exception {
        Fixture f = new Fixture(); f.load();
        Method setting = Settings.class.getMethod("booleanValue", String.class, boolean.class);
        HookParam result = f.call(setting, null, "throw", true);
        assertTrue(result.throwable() instanceof IllegalArgumentException);
    }

    @Test public void countLengthObjectsBoxedValuesAndMultipleStringReadersAreNotHooked() throws Exception {
        Fixture f = new Fixture(); f.load();
        assertFalse(f.callbacks.keySet().stream().anyMatch(m -> m.getReturnType() != boolean.class));
        assertEquals(5, new ReaderFixture().integer(1, 5, "studio_publish_hashtag_max_limit", true));
        assertEquals(List.of(Settings.class.getMethod("booleanValue", String.class, boolean.class)),
                UnlimitedHashtagsModule.booleanReaders(Settings.class, true));
        for (Method method : UnlimitedHashtagsModule.booleanReaders(ReaderFixture.class, false)) {
            assertFalse(method.getName().equals("twoKeys"));
            assertFalse(method.getName().equals("staticTrap"));
        }
    }

    @Test public void settingsOnlyReaderAndMissingSingletonCannotMasqueradeAsExperimentReader() {
        assertFalse(UnlimitedHashtagsModule.compatibleReader(Settings.class));
        assertFalse(UnlimitedHashtagsModule.compatibleReader(ReaderFixture.Incomplete.class));
        assertFalse(UnlimitedHashtagsModule.compatibleReader(NoSingleton.class));
        assertTrue(UnlimitedHashtagsModule.compatibleReader(ReaderFixture.Renamed.class));
    }

    @Test public void renamedMethodsAndLegacyClassHintAreSupportedWithoutVersionPinning() throws Exception {
        Fixture f = new Fixture(); f.reader = ReaderFixture.Renamed.class; f.useLegacy = true;
        f.version = 999999999L; f.load();
        assertEquals(2, f.callbacks.size());
        assertTrue(f.lookups.contains("X.09tK"));
        Method renamed = ReaderFixture.Renamed.class.getMethod("b", int.class, String.class, boolean.class, boolean.class);
        assertEquals(false, f.call(renamed, new ReaderFixture.Renamed(), 1,
                UnlimitedHashtagsModule.FLAG, true, true).result());
    }

    @Test public void structuralCandidatesMustResolveUniquely() {
        Fixture f = new Fixture();
        assertSame(ReaderFixture.class, UnlimitedHashtagsModule.uniqueReader(f.context(),
                List.of("missing", ReaderFixture.class.getName(), ReaderFixture.class.getName())));
        assertThrows(IllegalStateException.class, () -> UnlimitedHashtagsModule.uniqueReader(f.context(),
                List.of(ReaderFixture.class.getName(), ReaderFixture.Renamed.class.getName())));
        assertThrows(IllegalStateException.class, () -> UnlimitedHashtagsModule.uniqueReader(f.context(), List.of("missing")));
    }

    @Test public void disabledOrSecondaryProcessInstallsNothing() throws Exception {
        Fixture f = new Fixture(); f.config = "enabled=false"; f.load();
        assertTrue(f.callbacks.isEmpty()); assertTrue(f.lookups.isEmpty());
        f = new Fixture(); f.mainProcess = false; f.load();
        assertTrue(f.callbacks.isEmpty()); assertTrue(f.lookups.isEmpty());
    }

    @Test public void invalidConfigIncompatibleHostAndMissingReadersFailBeforeInstallingHooks() {
        for (int variant = 0; variant < 7; variant++) {
            Fixture f = new Fixture();
            if (variant == 0) f.config = "enabled=treu";
            if (variant == 1) f.packageName = "other.app";
            if (variant == 2) f.supported = false;
            if (variant == 3) f.available = false;
            if (variant == 4) f.reader = ReaderFixture.Incomplete.class;
            if (variant == 5) f.settings = null;
            if (variant == 6) f.settings = NoSingleton.class;
            assertThrows(Exception.class, f::load);
            assertTrue(f.callbacks.isEmpty());
        }
    }

    @Test public void partialFailuresRollBackInReverseOrderAndRetainedCallbacksStayInactive() throws Exception {
        for (String mode : List.of("null", "rejected", "throw")) {
            Fixture f = new Fixture(); f.failure = mode;
            assertThrows(IllegalStateException.class, f::load);
            assertEquals(2, f.unhooked.size());
            List<Method> installed = new ArrayList<>(f.callbacks.keySet());
            assertEquals(installed.get(1), f.unhooked.get(0));
            assertEquals(installed.get(0), f.unhooked.get(1));
            for (Method method : installed) {
                assertEquals(true, f.call(method, new ReaderFixture(),
                        arguments(method, UnlimitedHashtagsModule.FLAG)).result());
            }
        }
    }

    @Test public void unloadAndReloadDoNotReactivateCallbacksThatFailedToUnhook() throws Exception {
        Fixture f = new Fixture(); f.load();
        Map<Method, HookCallback> old = new LinkedHashMap<>(f.callbacks);
        f.brokenUnhooks = true; f.module.onUnload(); f.module.onUnload();
        assertEquals(4, f.unhooked.size());
        f.load();
        for (Map.Entry<Method, HookCallback> entry : old.entrySet()) {
            HookParam param = new HookParam(new ReaderFixture(), arguments(entry.getKey(), UnlimitedHashtagsModule.FLAG));
            try { entry.getValue().before(param); }
            catch (Throwable failure) { throw new AssertionError(failure); }
            assertFalse(param.returnsImmediately());
            assertEquals(false, f.call(entry.getKey(), new ReaderFixture(),
                    arguments(entry.getKey(), UnlimitedHashtagsModule.FLAG)).result());
        }
        assertThrows(IllegalStateException.class, f::load);
    }

    @Test public void propertyParsingSupportsBomCommentsWhitespaceAndEmptyConfig() throws Exception {
        assertTrue(UnlimitedHashtagsModule.enabled(""));
        assertTrue(UnlimitedHashtagsModule.enabled(null));
        assertTrue(UnlimitedHashtagsModule.enabled("\uFEFF# enabled=false\nenabled = TRUE\n"));
        assertFalse(UnlimitedHashtagsModule.enabled("enabled = false\n"));
        assertThrows(IllegalArgumentException.class, () -> UnlimitedHashtagsModule.enabled("enabled=1"));
    }

    private static Object[] arguments(Method method, String key) {
        Class<?>[] parameters = method.getParameterTypes(); Object[] args = new Object[parameters.length];
        for (int i = 0; i < args.length; i++) {
            args[i] = parameters[i] == String.class ? key : parameters[i] == boolean.class ? Boolean.TRUE : Integer.valueOf(31744);
        }
        return args;
    }

    public static class Settings {
        public static boolean booleanValue(String key, boolean fallback) {
            if ("throw".equals(key)) throw new IllegalArgumentException("native setting failure");
            return true;
        }
        public static int intValue(String key, int fallback) { return fallback; }
        public static String text(String key, String fallback) { return fallback; }
        public static Boolean boxed(String key, boolean fallback) { return fallback; }
        public boolean instanceTrap(String key, boolean fallback) { return true; }
    }
    public static class NoSingleton extends ReaderFixture { }

    private static final class Fixture implements HookApi {
        final UnlimitedHashtagsModule module = new UnlimitedHashtagsModule();
        final Map<Method, HookCallback> callbacks = new LinkedHashMap<>();
        final List<Method> unhooked = new ArrayList<>();
        final List<String> lookups = new ArrayList<>(), logs = new ArrayList<>();
        final ClassLoader loader = getClass().getClassLoader();
        Class<?> reader = ReaderFixture.class, settings = Settings.class;
        String config = "", packageName = "com.zhiliaoapp.musically", failure;
        long version = 2024800040L;
        boolean available = true, supported = true, mainProcess = true, useLegacy, brokenUnhooks;
        int attempts;
        void load() throws Exception { attempts = 0; module.onLoad(context()); }

        ModuleContext context() {
            HostInfo host = (HostInfo) Proxy.newProxyInstance(loader, new Class<?>[]{HostInfo.class}, (p, m, a) -> {
                switch (m.getName()) {
                    case "packageName": return packageName;
                    case "adapterSupported": return supported;
                    case "versionCode": return version;
                    default: throw new AssertionError(m);
                }
            });
            ConfigSnapshot snapshot = (ConfigSnapshot) Proxy.newProxyInstance(loader,
                    new Class<?>[]{ConfigSnapshot.class}, (p, m, a) -> {
                        if (m.getName().equals("text")) return config;
                        throw new AssertionError(m);
                    });
            ModuleLogger log = new ModuleLogger() {
                @Override public void log(Level level, String message) { logs.add(message); }
                @Override public void log(Level level, String message, Throwable error) { logs.add(message); }
            };
            return (ModuleContext) Proxy.newProxyInstance(loader, new Class<?>[]{ModuleContext.class}, (p, m, a) -> {
                switch (m.getName()) {
                    case "isMainProcess": return mainProcess;
                    case "host": return host;
                    case "hooks": return this;
                    case "config": return snapshot;
                    case "hostClassLoader": return loader;
                    case "hostContext": return null;
                    case "log": return log;
                    default: throw new AssertionError(m);
                }
            });
        }

        @Override public boolean isAvailable() { return available; }
        @Override public String backendName() { return "test"; }
        @Override public Class<?> findClass(String name) { throw new AssertionError("Use host loader"); }
        @Override public Class<?> findClass(String name, ClassLoader loader) {
            assertSame(this.loader, loader); lookups.add(name);
            if (name.equals(UnlimitedHashtagsModule.SETTINGS)) return settings;
            if (name.equals(UnlimitedHashtagsModule.READER)) return useLegacy ? null : reader;
            if (name.equals("X.09tK")) return useLegacy ? reader : null;
            if (name.equals(ReaderFixture.class.getName())) return ReaderFixture.class;
            if (name.equals(ReaderFixture.Renamed.class.getName())) return ReaderFixture.Renamed.class;
            return null;
        }
        @Override public HookResult hook(Member target, HookCallback callback) {
            Method method = (Method) target;
            if (++attempts == 3 && failure != null) {
                if (failure.equals("null")) return null;
                if (failure.equals("throw")) throw new IllegalStateException("install failed");
                return HookResult.failed(HookResult.ERR_BACKEND_FAILURE, "install failed");
            }
            callbacks.put(method, callback);
            return HookResult.hooked(new HookHandle() {
                @Override public String targetDescription() { return method.toString(); }
                @Override public boolean unhook() {
                    unhooked.add(method);
                    if (brokenUnhooks) throw new IllegalStateException("unhook failed");
                    return true;
                }
            });
        }
        HookParam call(Method method, Object receiver, Object... args) {
            HookParam param = new HookParam(receiver, args);
            try {
                HookCallback callback = callbacks.get(method); callback.before(param);
                if (!param.returnsImmediately()) {
                    try { param.setResult(method.invoke(receiver, args)); }
                    catch (InvocationTargetException failure) { param.setThrowable(failure.getCause()); }
                    param.clearImmediateReturn();
                }
                callback.after(param); return param;
            } catch (Throwable failure) { throw new AssertionError(failure); }
        }
    }
}
