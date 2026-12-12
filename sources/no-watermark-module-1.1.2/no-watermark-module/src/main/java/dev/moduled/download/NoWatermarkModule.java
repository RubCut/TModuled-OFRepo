package dev.moduled.download;

import android.content.pm.ApplicationInfo;
import dev.moduled.discovery.DexScanner;
import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.TModule;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/** Independent TModules hooks for the source-selection approach in MargyT by narezany. */
public final class NoWatermarkModule implements TModule {
    private final List<HookHandle> handles = new ArrayList<>();
    private AtomicBoolean active = new AtomicBoolean();
    private FutureTask<Void> discovery;
    private final SelectionResolver resolver;
    private final Executor executor;

    interface SelectionResolver {
        List<DownloadAdapter.Selection> resolve(ModuleContext context, DownloadAdapter adapter) throws Exception;
    }

    public NoWatermarkModule() {
        this(NoWatermarkModule::discover, command -> {
            Thread thread = new Thread(command, "moduled-download-discovery");
            thread.setDaemon(true);
            thread.start();
        });
    }

    NoWatermarkModule(SelectionResolver resolver, Executor executor) {
        this.resolver = resolver;
        this.executor = executor;
    }

    @Override public synchronized void onLoad(ModuleContext context) throws Exception {
        if (active.get() || !handles.isEmpty()) throw new IllegalStateException("No watermark is already loaded");
        if (!context.isMainProcess()) return;
        DownloadConfig config = DownloadConfig.parse(context.config().text());
        if (!config.enabled) {
            context.log().i("No watermark disabled by config; hooksInstalled=0");
            return;
        }
        if (!"com.zhiliaoapp.musically".equals(context.host().packageName())) {
            throw new UnsupportedOperationException(
                    "No watermark requires TikTok");
        }
        if (context.hooks() == null || !context.hooks().isAvailable()) {
            throw new IllegalStateException("No watermark: hook backend unavailable");
        }

        AtomicBoolean enabled = new AtomicBoolean();
        AtomicBoolean warned = new AtomicBoolean();
        AtomicBoolean modelSourceReported = new AtomicBoolean();
        AtomicBoolean missingSourceReported = new AtomicBoolean();
        active = enabled;
        try {
            DownloadAdapter adapter = new DownloadAdapter(
                    requireClass(context, DownloadAdapter.VIDEO),
                    requireClass(context, DownloadAdapter.URL),
                    requireClass(context, DownloadAdapter.AWEME), config.playbackFallback);
            // The stable model hook is usable independently of optional selector layouts.
            install(context, adapter.download, new HookCallback() {
                @Override public void after(HookParam param) {
                    if (!enabled.get() || param.throwable() != null) return;
                    Object clean = adapter.cleanSource(param.thisObject());
                    if (clean != null) {
                        param.setResult(clean);
                        if (modelSourceReported.compareAndSet(false, true)) {
                            context.log().i("No watermark: clean source selected by video getter");
                        }
                    } else if (missingSourceReported.compareAndSet(false, true)) {
                        context.log().w("No watermark: no usable clean video source; keeping native download URL"
                                + "; playbackFallback=" + config.playbackFallback);
                    }
                }
            });
            enabled.set(true);
            context.log().i("No watermark 1.1.2: stable model hook installed; discovering native selectors in background"
                    + "; playbackFallback=" + config.playbackFallback + "; based on MargyT by narezany");
            discovery = new FutureTask<>(() -> {
                discoverAndInstall(context, adapter, enabled, warned);
                return null;
            });
            executor.execute(discovery);
        } catch (Exception | LinkageError failure) {
            onUnload();
            throw failure;
        }
    }

    private static List<DownloadAdapter.Selection> discover(ModuleContext context, DownloadAdapter adapter) throws Exception {
        if (context.hostContext() == null) throw new IllegalStateException("Host APK location unavailable");
        ApplicationInfo app = context.hostContext().getApplicationInfo();
        Set<File> apks = new LinkedHashSet<>();
        if (app.sourceDir != null) apks.add(new File(app.sourceDir));
        if (app.splitSourceDirs != null) {
            for (String path : app.splitSourceDirs) if (path != null) apks.add(new File(path));
        }
        List<DownloadTargetDiscovery.Spec> specs = DownloadTargetDiscovery.findInApks(apks,
                DexScanner.descriptor(DownloadAdapter.VIDEO), DexScanner.descriptor(DownloadAdapter.URL),
                DexScanner.descriptor(DownloadAdapter.AWEME), new File(context.dataDirectory(), "discovery-cache"));
        List<DownloadAdapter.Selection> selections = new ArrayList<>();
        for (DownloadTargetDiscovery.Spec spec : specs) {
            selections.add(adapter.selection(requireClass(context, spec.owner), spec));
        }
        return selections;
    }

    private void discoverAndInstall(ModuleContext context, DownloadAdapter adapter,
                                    AtomicBoolean enabled, AtomicBoolean warned) {
        List<DownloadAdapter.Selection> selections;
        try {
            selections = resolver.resolve(context, adapter);
        } catch (Exception | LinkageError failure) {
            if (enabled.get()) context.log().w("No watermark: selector discovery failed ("
                    + failure.getClass().getSimpleName() + "); stable getter only; native watermark paths may remain");
            return;
        }
        synchronized (this) {
            if (!enabled.get() || active != enabled) return;
            if (selections.isEmpty()) {
                context.log().w("No watermark: no unambiguous native selector found; stable getter only; "
                        + "native watermark paths may remain");
                return;
            }
            int first = handles.size();
            AtomicBoolean selectionActive = new AtomicBoolean();
            AtomicBoolean nativeSourceReported = new AtomicBoolean();
            try {
                for (DownloadAdapter.Selection selection : selections) {
                    HookCallback callback = new HookCallback() {
                        @Override public void after(HookParam param) {
                            if (!enabled.get() || !selectionActive.get() || param.throwable() != null) return;
                            try {
                                if (selection.replaceSelection(param.thisObject(), param.arg(0))
                                        && nativeSourceReported.compareAndSet(false, true)) {
                                    context.log().i("No watermark: clean source applied to native download selector"
                                            + "; separate cache key set; local watermark disabled");
                                }
                            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                                if (warned.compareAndSet(false, true)) {
                                    // Signed media URLs must never be included in diagnostics.
                                    context.log().w("No watermark: native selection could not be updated ("
                                            + failure.getClass().getSimpleName() + ")");
                                }
                            }
                        }
                    };
                    for (Method method : selection.methods) install(context, method, callback);
                }
                selectionActive.set(true);
                context.log().i("No watermark: hooksInstalled=" + handles.size() + "; native selectors=" + selections.size()
                        + "; targets resolved from getter calls and field roles, independent of TikTok version numbers");
            } catch (RuntimeException | LinkageError failure) {
                selectionActive.set(false);
                unhookFrom(first);
                context.log().w("No watermark: selector hooks rolled back (" + failure.getClass().getSimpleName()
                        + "); stable getter only; native watermark paths may remain");
            }
        }
    }

    private static Class<?> requireClass(ModuleContext context, String name) {
        Class<?> type = context.hooks().findClass(name, context.hostClassLoader());
        if (type == null) throw new IllegalStateException("No watermark: missing target " + name);
        return type;
    }

    private void install(ModuleContext context, Method target, HookCallback callback) {
        HookResult result = context.hooks().hook(target, callback);
        if (result == null || !result.isSuccess() || result.handle() == null) {
            throw new IllegalStateException("No watermark: hook failed for " + target.getName()
                    + ": " + (result == null ? "no result" : result.errorCode()));
        }
        handles.add(result.handle());
    }

    @Override public synchronized void onUnload() {
        active.set(false);
        if (discovery != null) { discovery.cancel(true); discovery = null; }
        unhookFrom(0);
    }

    private void unhookFrom(int first) {
        for (int i = handles.size() - 1; i >= first; i--) {
            try { handles.get(i).unhook(); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        handles.subList(first, handles.size()).clear();
    }
}
