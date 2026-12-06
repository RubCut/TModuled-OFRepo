package dev.moduled.garland;

import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.TModule;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public final class ChristmasGarlandModule implements TModule {
    private final List<HookHandle> handles = new ArrayList<>();
    private volatile GarlandController controller;

    @Override public synchronized void onLoad(ModuleContext context) throws Exception {
        if (controller != null) throw new IllegalStateException("Christmas garland already loaded");
        if (context == null || !context.isMainProcess()) return;
        Properties config = new Properties();
        String text = context.config().text();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        config.load(new StringReader(text));
        String enabled = config.getProperty("enabled", "true").trim();
        if (enabled.equalsIgnoreCase("false")) {
            context.log().i("Christmas garland disabled; hooksInstalled=0");
            return;
        }
        if (!enabled.equalsIgnoreCase("true")) throw new IllegalArgumentException("Expected true or false for enabled");
        if (!"com.zhiliaoapp.musically".equals(context.host().packageName()) || !context.host().adapterSupported()) {
            throw new UnsupportedOperationException("Christmas garland requires a supported TikTok runtime adapter");
        }
        if (context.hooks() == null || !context.hooks().isAvailable()) {
            throw new IllegalStateException("Christmas garland hook backend unavailable");
        }
        FeedTargets targets = FeedTargets.resolve(context.hooks(), context.hostClassLoader());
        GarlandController created = new GarlandController(targets, context.log());
        controller = created;
        try {
            install(context, targets.bind, new HookCallback() {
                @Override public void after(HookParam param) {
                    if (controller == created && param.throwable() == null) created.bind(param.thisObject(), param.arg(1));
                }
            });
            install(context, targets.mediaBind, new HookCallback() {
                @Override public void after(HookParam param) {
                    if (controller == created && param.throwable() == null) created.bindCurrent(param.thisObject());
                }
            });
            HookCallback remove = new HookCallback() {
                @Override public void before(HookParam param) {
                    if (controller == created) created.remove(param.thisObject());
                }
            };
            install(context, targets.unbind, remove);
            install(context, targets.destroy, remove);
            context.log().i("Christmas garland 1.0.3: hooksInstalled=" + handles.size()
                    + "; recommendations only; videos and photos; bind=" + targets.bind.getName()
                    + "; mediaBind=" + targets.mediaBind.getName()
                    + "; player=" + targets.player.getName());
        } catch (Exception | LinkageError failure) {
            onUnload();
            throw failure;
        }
    }

    private void install(ModuleContext context, Method target, HookCallback callback) {
        HookResult result = context.hooks().hook(target, callback);
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException("Christmas garland hook failed: " + target.getName()
                    + (result == null ? "" : "; " + result.errorCode() + ": " + result.message()));
        }
        handles.add(result.handle());
    }

    @Override public synchronized void onUnload() {
        GarlandController previous = controller;
        controller = null;
        if (previous != null) previous.close();
        for (int i = handles.size() - 1; i >= 0; i--) {
            try { handles.get(i).unhook(); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        handles.clear();
    }
}
