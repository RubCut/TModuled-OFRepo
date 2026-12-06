package dev.moduled.videodate;

import android.content.pm.ApplicationInfo;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.TModule;
import dev.moduled.discovery.DexScanner;
import java.io.File;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shows TikTok's own author/date metadata in recommendations. */
public final class VideoDateModule implements TModule {
    private AtomicBoolean loaded = new AtomicBoolean();
    private FutureTask<Void> discovery;
    private NativeDateHooks installed;
    private DateDiagnosticLog log;
    private DateDiagnosticUi reportUi;
    private NativeDateUiProbe uiProbe;
    private boolean diagnostics;

    @Override public synchronized void onLoad(ModuleContext context) throws Exception {
        if (loaded.get()) throw new IllegalStateException("Video date already loaded");
        if (context == null || !context.isMainProcess()) return;
        log = new DateDiagnosticLog(context.log());
        log.i("Module loaded; host=" + context.host().packageName() + " " + context.host().versionName()
                + "; runtime=" + context.runtimeVersion() + "; adapterSupported=" + context.host().adapterSupported());
        diagnostics = diagnostics(context.config().text());
        if (diagnostics) {
            try { reportUi = new DateDiagnosticUi(context.hostContext(), log); }
            catch (RuntimeException | LinkageError failure) { log.w("Report UI unavailable: " + failure); }
        }
        if (!enabled(context.config().text())) {
            log.i("Video date disabled by config; hooksInstalled=0");
            return;
        }
        if (!"com.zhiliaoapp.musically".equals(context.host().packageName())
                || !context.host().adapterSupported()) {
            log.w("Unsupported TikTok runtime adapter; hooksInstalled=0");
            throw new UnsupportedOperationException("Video date requires TikTok with a supported runtime adapter");
        }
        if (context.hooks() == null || !context.hooks().isAvailable()) {
            log.w("Hook backend unavailable; hooksInstalled=0");
            throw new IllegalStateException("Video date hook backend unavailable");
        }
        log.i("Hook backend=" + context.hooks().backendName());
        AtomicBoolean generation = new AtomicBoolean(true);
        loaded = generation;
        long started = System.nanoTime();
        try {
            Class<?> vm = requireClass(context, NativeDateTargetDiscovery.AUTHOR_VM);
            Class<?> item = requireClass(context, NativeDateTargetDiscovery.ITEM);
            Class<?> aweme = requireClass(context, NativeDateTargetDiscovery.AWEME);
            Class<?> pair = requireClass(context, "kotlin.Pair");
            Method renderer = NativeDateRuntimeTargets.renderer(vm, item);
            NativeDateHooks.Repair repair = NativeDateRuntimeTargets.repair(renderer, item, aweme, pair, log);
            installRenderer(context, renderer, repair, "startup");
            log.i("Video date: startup hook ready in " + ((System.nanoTime() - started) / 1_000_000) + " ms");
        } catch (Exception | LinkageError failure) {
            log.w("Video date: startup contract unavailable; using APK discovery; " + failure);
        }
        if (installed != null && !diagnostics) return;
        try {
            List<File> apks = hostApks(context);
            discovery = new FutureTask<>(() -> {
                discoverAndInstall(context, apks, generation);
                return null;
            });
            Thread thread = new Thread(discovery, "moduled-native-date-discovery");
            thread.setDaemon(true);
            thread.start();
            log.i(installed == null ? "Video date: discovering the native author/date path in background"
                    : "Video date: discovering optional UI diagnostics in background; date hook already active");
        } catch (RuntimeException | LinkageError failure) {
            if (installed != null) {
                log.w("Video date: optional diagnostics unavailable; date hook remains active; " + failure);
                return;
            }
            onUnload();
            throw failure;
        }
    }

    private void discoverAndInstall(ModuleContext context, List<File> apks, AtomicBoolean generation) {
        try {
            NativeDateTargetDiscovery.Target targets = NativeDateTargetDiscovery.discover(apks);
            synchronized (this) {
                if (!generation.get() || loaded != generation) return;
                if (installed == null) installDiscoveredRenderer(context, targets);
                if (!diagnostics) return;
                NativeDateHooks hooks = installed;
                try {
                    if (targets.uiCallback == null) throw new IllegalStateException("Native date UI target missing or ambiguous");
                    Method callback = requireClass(context, DexScanner.className(targets.uiCallback.owner))
                            .getDeclaredMethod(targets.uiCallback.name, Object.class, Object.class);
                    Field view = requireClass(context, NativeDateTargetDiscovery.AUTHOR_UI)
                            .getDeclaredField(targets.postTimeView.name);
                    NativeDateUiProbe observer = new NativeDateUiProbe();
                    observer.install(context.hooks(), callback, view, log);
                    uiProbe = observer;
                    log.counters(() -> hooks.summary() + "\n" + observer.summary());
                    log.i("Read-only UI observer=" + callback.getDeclaringClass().getName()
                            + "->" + callback.getName() + "; dateView=" + view.getName());
                } catch (Exception | LinkageError failure) {
                    log.w("Date UI observer unavailable: " + failure);
                }
            }
        } catch (Exception | LinkageError failure) {
            if (generation.get()) log.w("Video date: APK discovery failed; rendererHookInstalled="
                    + (installed == null ? 0 : 1) + "; " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private void installDiscoveredRenderer(ModuleContext context, NativeDateTargetDiscovery.Target targets)
            throws ReflectiveOperationException {
        Class<?> vm = requireClass(context, NativeDateTargetDiscovery.AUTHOR_VM);
        Class<?> item = requireClass(context, NativeDateTargetDiscovery.ITEM);
        Class<?> aweme = requireClass(context, NativeDateTargetDiscovery.AWEME);
        Class<?> state = requireClass(context,
                DexScanner.className(targets.renderer.parameters.get(0)));
        Method renderer = vm.getDeclaredMethod(targets.renderer.name, state, item);
        Class<?> concreteState = requireClass(context, DexScanner.className(targets.stateOwner));
        Class<?> pair = requireClass(context, "kotlin.Pair");
        Constructor<?> stateConstructor = concreteState.getDeclaredConstructor(
                String.class, int.class, int.class, pair, String.class);
        List<Field> stateFields = new ArrayList<>();
        for (DexScanner.FieldRef field : targets.stateFields) {
            Field actual = concreteState.getDeclaredField(field.name);
            if (Modifier.isStatic(actual.getModifiers())) throw new IllegalStateException("Static author state field");
            stateFields.add(actual);
        }
        Method getAweme = item.getMethod("getAweme");
        Method getCreateTime = aweme.getMethod("getCreateTime");
        Method isAd = aweme.getMethod("isAd");
        Field event = item.getField("mEventType");
        if (Modifier.isStatic(renderer.getModifiers()) || renderer.getReturnType() != state
                || !state.isAssignableFrom(concreteState)
                || getAweme.getReturnType() != aweme || getCreateTime.getReturnType() != long.class
                || isAd.getReturnType() != boolean.class || event.getType() != String.class
                || Modifier.isStatic(event.getModifiers())) {
            throw new IllegalStateException("Incompatible native TikTok author/date API");
        }
        NativeDateRepair repair = new NativeDateRepair(renderer, item, event, getAweme,
                getCreateTime, isAd, stateConstructor, stateFields, log);
        installRenderer(context, renderer, repair, "APK discovery");
    }

    private void installRenderer(ModuleContext context, Method renderer, NativeDateHooks.Repair repair, String source) {
        NativeDateHooks hooks = new NativeDateHooks();
        hooks.install(context.hooks(), renderer, repair, log);
        installed = hooks;
        log.counters(() -> hooks.summary() + "\nuiObserverInstalled=0");
        log.i("Video date 1.1.4: rendererHookInstalled=1; source=" + source
                + "; native renderer=" + renderer.getDeclaringClass().getName() + "->" + renderer.getName());
    }

    private static Class<?> requireClass(ModuleContext context, String name) {
        Class<?> type = context.hooks().findClass(name, context.hostClassLoader());
        if (type == null) throw new IllegalStateException("Missing TikTok date class: " + name);
        return type;
    }

    private static List<File> hostApks(ModuleContext context) {
        if (context.hostContext() == null) throw new IllegalStateException("Host APK paths unavailable");
        ApplicationInfo app = context.hostContext().getApplicationInfo();
        Set<File> apks = new LinkedHashSet<>();
        if (app.sourceDir != null) apks.add(new File(app.sourceDir));
        if (app.splitSourceDirs != null) {
            for (String path : app.splitSourceDirs) if (path != null) apks.add(new File(path));
        }
        if (apks.isEmpty()) throw new IllegalStateException("Host APK paths unavailable");
        return new ArrayList<>(apks);
    }

    static boolean enabled(String text) throws java.io.IOException {
        return flag(text, "enabled", true);
    }

    static boolean diagnostics(String text) throws java.io.IOException {
        return flag(text, "diagnostics", false);
    }

    private static boolean flag(String text, String name, boolean fallback) throws java.io.IOException {
        Properties config = new Properties();
        if (text != null && text.startsWith("\uFEFF")) text = text.substring(1);
        config.load(new StringReader(text == null ? "" : text));
        String value = config.getProperty(name, Boolean.toString(fallback)).trim();
        if (value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("Expected true or false for " + name);
    }

    @Override public synchronized void onUnload() {
        loaded.set(false);
        if (discovery != null) {
            discovery.cancel(true);
            discovery = null;
        }
        if (installed != null) {
            installed.close();
            installed = null;
        }
        if (uiProbe != null) { uiProbe.close(); uiProbe = null; }
        if (reportUi != null) { reportUi.close(); reportUi = null; }
    }
}
