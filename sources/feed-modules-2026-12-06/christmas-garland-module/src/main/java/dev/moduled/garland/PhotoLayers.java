package dev.moduled.garland;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;

/** Locates the real photo pager, not EmptyFeedPlayerView's dummy video view. */
final class PhotoLayers {
    private final Map<Class<?>, Boolean> pagerTypes = new WeakHashMap<>();

    ViewGroup findPager(View root) {
        ArrayDeque<View> remaining = new ArrayDeque<>();
        remaining.add(root);
        ViewGroup found = null;
        int visited = 0;
        while (!remaining.isEmpty()) {
            if (++visited > 2048) return null;
            View next = remaining.removeFirst();
            if (!(next instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) next;
            Class<?> type = group.getClass();
            Boolean matches = pagerTypes.get(type);
            if (matches == null) {
                matches = isPagerType(type);
                pagerTypes.put(type, matches);
            }
            if (matches) {
                if (found != null) return null;
                found = group;
                // Individual pages can contain arbitrary embedded content. Do not
                // search inside the pager or move the decoration when it scrolls.
                continue;
            }
            for (int i = 0; i < group.getChildCount(); i++) remaining.addLast(group.getChildAt(i));
        }
        return found;
    }

    static boolean isPagerType(Class<?> type) {
        try {
            return api(type.getMethod("getOnFYP"), boolean.class)
                    && api(type.getMethod("setOnFYP", boolean.class), void.class)
                    && api(type.getMethod("getEnterFrom"), String.class);
        } catch (NoSuchMethodException | SecurityException ignored) {
            return false;
        }
    }

    private static boolean api(Method method, Class<?> result) {
        return !Modifier.isStatic(method.getModifiers()) && method.getReturnType() == result;
    }

    static boolean supportsLayer(ViewGroup layer) {
        if (layer instanceof FrameLayout) return true;
        for (Class<?> type = layer.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals("androidx.constraintlayout.widget.ConstraintLayout")) return true;
        }
        return false;
    }
}
