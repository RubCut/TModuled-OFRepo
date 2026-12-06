package dev.moduled.garland;

import android.view.View;
import android.view.ViewGroup;
import dev.moduled.api.HookApi;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/** Uses the actual cell API; the obfuscated bind/container names are found by signature. */
public final class FeedTargets {
    public static final String BASE = "com.ss.android.ugc.aweme.feed.adapter.VideoBaseCell";
    public static final String CELL = "com.ss.android.ugc.aweme.feed.adapter.VideoViewCell";
    public static final String ITEM = "com.ss.android.ugc.aweme.feed.model.VideoItemParams";
    public static final String AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme";
    public static final String PHOTOS = "com.ss.android.ugc.aweme.ui.feed.cell.FeedPhotosViewHolder";

    final Class<?> cell, photos;
    final Method bind, mediaBind, root, video, player, cellEvent, itemEvent, unbind, destroy;
    final Field currentItem;

    private FeedTargets(Class<?> base, Class<?> cell, Class<?> item, Class<?> aweme, Class<?> photos)
            throws ReflectiveOperationException {
        if (!base.isAssignableFrom(cell)) throw new IllegalStateException("Unexpected TikTok cell hierarchy");
        if (photos != null && !cell.isAssignableFrom(photos)) throw new IllegalStateException("Unexpected TikTok photo hierarchy");
        this.cell = cell;
        this.photos = photos;
        bind = unique(base, void.class, true, int.class, item);
        // Normal feed binding calls AssemReusedContainer directly, bypassing bind.
        mediaBind = unique(cell, void.class, false, aweme, int.class, boolean.class);
        currentItem = itemField(base, item);
        player = unique(cell, ViewGroup.class, true);
        root = instance(base, "getContainerView", View.class);
        video = instance(cell, "getVideoView", View.class);
        cellEvent = instance(cell, "getEventType", String.class);
        itemEvent = instance(item, "getEventType", String.class);
        unbind = instance(cell, "unBind", void.class);
        destroy = instance(cell, "onDestroyView", void.class);
    }

    static FeedTargets resolve(HookApi api, ClassLoader loader) throws ReflectiveOperationException {
        return inspect(require(api, loader, BASE), require(api, loader, CELL), require(api, loader, ITEM),
                require(api, loader, AWEME), require(api, loader, PHOTOS));
    }

    public static FeedTargets inspect(Class<?> base, Class<?> cell, Class<?> item, Class<?> aweme)
            throws ReflectiveOperationException {
        return inspect(base, cell, item, aweme, null);
    }

    public static FeedTargets inspect(Class<?> base, Class<?> cell, Class<?> item, Class<?> aweme, Class<?> photos)
            throws ReflectiveOperationException {
        return new FeedTargets(base, cell, item, aweme, photos);
    }

    private static Class<?> require(HookApi api, ClassLoader loader, String name) {
        Class<?> type = api.findClass(name, loader);
        if (type == null) throw new IllegalStateException("Missing TikTok garland target: " + name);
        return type;
    }

    private static Method instance(Class<?> owner, String name, Class<?> result)
            throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name);
        if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != result) {
            throw new IllegalStateException("Incompatible TikTok method: " + method);
        }
        method.setAccessible(true);
        return method;
    }

    private static Method unique(Class<?> owner, Class<?> result, boolean requireFinal, Class<?>... args) {
        Method found = null;
        for (Method method : owner.getDeclaredMethods()) {
            int flags = method.getModifiers();
            if (Modifier.isStatic(flags) || Modifier.isAbstract(flags) || !Modifier.isPublic(flags)
                    || requireFinal && !Modifier.isFinal(flags) || method.getReturnType() != result
                    || !Arrays.equals(method.getParameterTypes(), args)) continue;
            if (found != null) throw new IllegalStateException("Ambiguous TikTok garland target in " + owner.getName());
            found = method;
        }
        if (found == null) throw new IllegalStateException("Missing TikTok garland signature in " + owner.getName());
        found.setAccessible(true);
        return found;
    }

    private static Field itemField(Class<?> base, Class<?> item) {
        Field found = null;
        for (Field field : base.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType() != item) continue;
            if (found != null) throw new IllegalStateException("Ambiguous TikTok current item in " + base.getName());
            found = field;
        }
        if (found == null) throw new IllegalStateException("Missing TikTok current item in " + base.getName());
        found.setAccessible(true);
        return found;
    }
}
