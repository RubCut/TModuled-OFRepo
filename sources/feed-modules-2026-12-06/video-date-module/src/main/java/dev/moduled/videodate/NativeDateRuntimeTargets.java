package dev.moduled.videodate;

import dev.moduled.api.ModuleLogger;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Resolves the stable renderer contract before the first feed item is bound. */
final class NativeDateRuntimeTargets {
    private NativeDateRuntimeTargets() { }

    static Method renderer(Class<?> vm, Class<?> item) {
        Method found = null;
        for (Method method : vm.getDeclaredMethods()) {
            Class<?>[] args = method.getParameterTypes();
            if (!method.getName().equals("paramSync2StateAccept") || Modifier.isStatic(method.getModifiers())
                    || method.isBridge() || method.isSynthetic() || args.length != 2 || args[1] != item
                    || args[0] == Object.class || args[0].isPrimitive() || args[0].isArray()
                    || method.getReturnType() != args[0]) continue;
            if (found != null) throw new IllegalStateException("Ambiguous native date renderer contract");
            found = method;
        }
        if (found == null) throw new IllegalStateException("Native date renderer contract unavailable");
        return found;
    }

    static NativeDateHooks.Repair repair(Method renderer, Class<?> item, Class<?> aweme,
                                          Class<?> pair, ModuleLogger log) throws ReflectiveOperationException {
        Method getAweme = item.getMethod("getAweme");
        Method getCreateTime = aweme.getMethod("getCreateTime");
        Method isAd = aweme.getMethod("isAd");
        Field event = item.getField("mEventType");
        if (getAweme.getReturnType() != aweme || getCreateTime.getReturnType() != long.class
                || isAd.getReturnType() != boolean.class || event.getType() != String.class
                || Modifier.isStatic(event.getModifiers()) || Modifier.isStatic(getAweme.getModifiers())
                || Modifier.isStatic(getCreateTime.getModifiers()) || Modifier.isStatic(isAd.getModifiers())) {
            throw new IllegalStateException("Incompatible native date model contract");
        }
        return new NativeDateHooks.Repair() {
            private volatile NativeDateRepair delegate;
            private Class<?> state;

            @Override public Object apply(Object vm, Object previous, Object videoItem, Object result)
                    throws ReflectiveOperationException {
                NativeDateRepair ready = delegate;
                if (ready == null) {
                    synchronized (this) {
                        ready = delegate;
                        if (ready == null) {
                            Class<?> concrete = result.getClass();
                            if (!renderer.getReturnType().isAssignableFrom(concrete)) {
                                throw new IllegalStateException("Unexpected native date state type");
                            }
                            Constructor<?> constructor = concrete.getDeclaredConstructor(
                                    String.class, int.class, int.class, pair, String.class);
                            List<Field> fields = stateFields(constructor, pair);
                            ready = new NativeDateRepair(renderer, item, event, getAweme, getCreateTime,
                                    isAd, constructor, fields, log);
                            state = concrete;
                            delegate = ready;
                            log.i("Video date: native state contract verified; state=" + concrete.getName()
                                    + "; postTimeText=" + fields.get(4).getName());
                        }
                    }
                }
                return result.getClass() == state ? ready.apply(vm, previous, videoItem, result) : result;
            }
        };
    }

    /** Finds constructor roles on a detached sentinel; never edits a host state. */
    static List<Field> stateFields(Constructor<?> constructor, Class<?> pair) throws ReflectiveOperationException {
        Class<?>[] types = {String.class, int.class, int.class, pair, String.class};
        if (!java.util.Arrays.equals(constructor.getParameterTypes(), types)) {
            throw new IllegalStateException("Unexpected native date state constructor");
        }
        constructor.setAccessible(true);
        Object[] markers = {"tmod_date_title", 47123, 47124, null, "tmod_date_time"};
        Object sentinel = constructor.newInstance(markers);
        String expected = "VideoAuthorInfoState(titleViewText=tmod_date_title, titleViewVisible=47123"
                + ", titleViewTabletFollowVisible=47124, titleVerifyInfo=null, postTimeText=tmod_date_time)";
        if (!expected.equals(sentinel.toString())) {
            throw new IllegalStateException("Native author state labels or constructor roles changed");
        }
        List<Field> fields = new ArrayList<>();
        for (Field field : constructor.getDeclaringClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                fields.add(field);
            }
        }
        if (fields.size() != types.length || constructor.getDeclaringClass().getSuperclass() != Object.class) {
            throw new IllegalStateException("Unexpected native date state fields");
        }
        List<Field> ordered = new ArrayList<>();
        for (int i = 0; i < markers.length; i++) {
            Field found = null;
            for (Field field : fields) {
                if (field.getType() != types[i] || !java.util.Objects.equals(markers[i], field.get(sentinel))) continue;
                if (found != null) throw new IllegalStateException("Ambiguous native date state role");
                found = field;
            }
            if (found == null || ordered.contains(found)) throw new IllegalStateException("Missing native date state role");
            ordered.add(found);
        }
        return ordered;
    }
}
