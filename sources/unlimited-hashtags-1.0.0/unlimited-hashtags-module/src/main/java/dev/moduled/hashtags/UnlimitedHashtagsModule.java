package dev.moduled.hashtags;

import android.content.pm.ApplicationInfo;
import dev.moduled.api.HookApi;
import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.ModuleContext;
import dev.moduled.api.TModule;
import java.io.File;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** MargyT Flags.java's hashtag switch, independently implemented with Module API hooks. */
public final class UnlimitedHashtagsModule implements TModule {
    static final String FLAG = "studio_publish_limit_hashtag_switch";
    static final String SETTINGS = "com.bytedance.ies.abmock.SettingsManager";
    static final String READER = "ms4.m";

    private final List<HookHandle> handles = new ArrayList<>();
    private AtomicBoolean active = new AtomicBoolean();

    @Override public synchronized void onLoad(ModuleContext context) throws Exception {
        if (!handles.isEmpty()) throw new IllegalStateException("Unlimited hashtags: already loaded");
        if (!context.isMainProcess()) return;
        if (!enabled(context.config().text())) {
            context.log().i("Unlimited hashtags disabled by config; hooksInstalled=0");
            return;
        }
        if (!"com.zhiliaoapp.musically".equals(context.host().packageName())
                || !context.host().adapterSupported()) {
            throw new UnsupportedOperationException("Unlimited hashtags requires TikTok with a supported runtime adapter");
        }
        HookApi hooks = context.hooks();
        if (hooks == null || !hooks.isAvailable()) {
            throw new IllegalStateException("Unlimited hashtags: hook backend unavailable");
        }

        AtomicBoolean enabled = new AtomicBoolean();
        AtomicBoolean seen = new AtomicBoolean();
        active = enabled;
        try {
            Class<?> settings = hooks.findClass(SETTINGS, context.hostClassLoader());
            Class<?> reader = findReader(context);
            List<Method> settingsReaders = booleanReaders(settings, true);
            List<Method> experimentReaders = booleanReaders(reader, false);
            if (settingsReaders.isEmpty() || experimentReaders.isEmpty()) {
                throw new IllegalStateException("Unlimited hashtags: incompatible boolean flag readers");
            }
            List<Method> targets = new ArrayList<>(settingsReaders);
            targets.addAll(experimentReaders);
            // Resolve every required target before installing the first hook.
            for (Method method : targets) {
                int keyIndex = Arrays.asList(method.getParameterTypes()).indexOf(String.class);
                HookResult result = hooks.hook(method, new HookCallback() {
                    @Override public void before(HookParam param) {
                        if (!enabled.get() || !FLAG.equals(param.arg(keyIndex))) return;
                        param.setResult(Boolean.FALSE);
                        if (seen.compareAndSet(false, true)) {
                            context.log().i("Hashtag limit flag read: " + FLAG + "=false");
                        }
                    }
                });
                if (result == null || !result.isSuccess() || result.handle() == null) {
                    throw new IllegalStateException("Unlimited hashtags: hook failed for " + method.getName()
                            + ": " + (result == null ? "no result" : result.errorCode()));
                }
                handles.add(result.handle());
            }
            enabled.set(true);
            context.log().i("Unlimited hashtags 1.0.0: hooksInstalled=" + handles.size()
                    + "; client caption hashtag count limit disabled when read; reader=" + reader.getName()
                    + "; based on MargyT by narezany. Caption length and server validation still apply.");
        } catch (Exception | LinkageError failure) {
            onUnload();
            throw failure;
        }
    }

    static boolean enabled(String text) throws java.io.IOException {
        Properties properties = new Properties();
        if (text != null && text.startsWith("\uFEFF")) text = text.substring(1);
        properties.load(new StringReader(text == null ? "" : text));
        String value = properties.getProperty("enabled", "true").trim();
        if (value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("Expected true or false for enabled");
    }

    private static Class<?> findReader(ModuleContext context) throws Exception {
        HookApi hooks = context.hooks();
        for (String hint : new String[]{READER, "X.09tK"}) {
            Class<?> candidate = hooks.findClass(hint, context.hostClassLoader());
            if (candidate != null && compatibleReader(candidate)) return candidate;
        }
        if (context.hostContext() == null) {
            throw new IllegalStateException("Unlimited hashtags: no compatible experiment reader");
        }
        ApplicationInfo app = context.hostContext().getApplicationInfo();
        Set<String> paths = new LinkedHashSet<>();
        if (app.sourceDir != null) paths.add(app.sourceDir);
        if (app.splitSourceDirs != null) Collections.addAll(paths, app.splitSourceDirs);
        Set<String> candidates = new LinkedHashSet<>();
        for (String path : paths) candidates.addAll(DexReaderDiscovery.findInApk(new File(path)));
        Class<?> found = uniqueReader(context, candidates);
        context.log().i("Hashtag experiment reader discovered by DEX structure: " + found.getName());
        return found;
    }

    static Class<?> uniqueReader(ModuleContext context, Iterable<String> names) {
        Class<?> found = null;
        for (String name : names) {
            Class<?> candidate = context.hooks().findClass(name, context.hostClassLoader());
            if (candidate == null || !compatibleReader(candidate)) continue;
            if (found != null && candidate != found) {
                throw new IllegalStateException("Unlimited hashtags: ambiguous experiment readers");
            }
            found = candidate;
        }
        if (found == null) throw new IllegalStateException("Unlimited hashtags: no compatible experiment reader");
        return found;
    }

    static boolean compatibleReader(Class<?> type) {
        boolean singleton = false;
        int shapes = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isAbstract(method.getModifiers()) || Modifier.isNative(method.getModifiers())) continue;
            if (Modifier.isStatic(method.getModifiers())) {
                singleton |= method.getReturnType() == type && method.getParameterCount() == 0;
            } else {
                shapes |= DexReaderDiscovery.readerShape(method.getReturnType(), method.getParameterTypes());
            }
        }
        return singleton && shapes == DexReaderDiscovery.ALL_SHAPES;
    }

    static List<Method> booleanReaders(Class<?> type, boolean isStatic) {
        List<Method> methods = new ArrayList<>();
        if (type == null) return methods;
        for (Method method : type.getDeclaredMethods()) {
            int flags = method.getModifiers();
            if (Modifier.isStatic(flags) != isStatic || Modifier.isAbstract(flags)
                    || Modifier.isNative(flags) || method.getReturnType() != boolean.class) continue;
            Class<?>[] parameters = method.getParameterTypes();
            if (Arrays.equals(parameters, new Class<?>[]{String.class, boolean.class})
                    || (!isStatic && (Arrays.equals(parameters,
                            new Class<?>[]{int.class, String.class, boolean.class, boolean.class})
                    || Arrays.equals(parameters,
                            new Class<?>[]{int.class, int.class, String.class, boolean.class, boolean.class})))) {
                methods.add(method);
            }
        }
        return methods;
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
