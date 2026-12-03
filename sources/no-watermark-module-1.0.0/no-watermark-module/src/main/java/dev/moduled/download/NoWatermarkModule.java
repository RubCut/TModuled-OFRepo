package dev.moduled.download;

import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.TModule;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Independent TModules hooks for the source-selection approach in MargyT by narezany. */
public final class NoWatermarkModule implements TModule {
    private final List<HookHandle> handles = new ArrayList<>();
    private AtomicBoolean active = new AtomicBoolean();

    @Override public synchronized void onLoad(ModuleContext context) throws Exception {
        if (!handles.isEmpty()) throw new IllegalStateException("No watermark is already loaded");
        if (!context.isMainProcess()) return;
        DownloadConfig config = DownloadConfig.parse(context.config().text());
        if (!config.enabled) {
            context.log().i("No watermark disabled by config; hooksInstalled=0");
            return;
        }
        if (!"com.zhiliaoapp.musically".equals(context.host().packageName())
                || context.host().versionCode() != DownloadAdapter.VERSION_CODE
                || !context.host().adapterSupported()) {
            throw new UnsupportedOperationException(
                    "No watermark requires TikTok 48.0.4 (2024800040) and a supported runtime adapter");
        }
        if (context.hooks() == null || !context.hooks().isAvailable()) {
            throw new IllegalStateException("No watermark: hook backend unavailable");
        }

        AtomicBoolean enabled = new AtomicBoolean();
        AtomicBoolean warned = new AtomicBoolean();
        active = enabled;
        try {
            DownloadAdapter adapter = new DownloadAdapter(
                    requireClass(context, DownloadAdapter.VIDEO),
                    requireClass(context, DownloadAdapter.URL),
                    requireClass(context, DownloadAdapter.AWEME),
                    requireClass(context, DownloadAdapter.SELECTOR), config.playbackFallback);
            // All targets have been validated before installing the first hook.
            install(context, adapter.download, new HookCallback() {
                @Override public void after(HookParam param) {
                    if (!enabled.get() || param.throwable() != null) return;
                    Object clean = adapter.cleanSource(param.thisObject());
                    if (clean != null) param.setResult(clean);
                }
            });
            HookCallback selection = new HookCallback() {
                @Override public void after(HookParam param) {
                    if (!enabled.get() || param.throwable() != null) return;
                    try {
                        adapter.replaceSelection(param.thisObject(), param.arg(0));
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                        if (warned.compareAndSet(false, true)) {
                            // Host errors can contain signed media URLs: log no arguments or message.
                            context.log().w("No watermark: native selection could not be updated ("
                                    + failure.getClass().getSimpleName() + ")");
                        }
                    }
                }
            };
            install(context, adapter.selectDownload, selection);
            install(context, adapter.selectPlayback, selection);
            enabled.set(true);
            context.log().i("No watermark 1.0.0: hooksInstalled=" + handles.size()
                    + "; TikTok 48.0.4; native Save video; playbackFallback=" + config.playbackFallback
                    + "; based on MargyT by narezany. Device download verification is required.");
        } catch (Exception | LinkageError failure) {
            onUnload();
            throw failure;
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
        for (int i = handles.size() - 1; i >= 0; i--) {
            try { handles.get(i).unhook(); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        handles.clear();
    }
}
