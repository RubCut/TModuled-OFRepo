package dev.moduled.videodate;

import dev.moduled.api.ModuleLogger;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reuses the profile renderer on a detached item, then copies only its date. */
final class NativeDateRepair implements NativeDateHooks.Repair {
    private final Method renderer, getAweme, getCreateTime, isAd;
    private final Constructor<?> itemConstructor, stateConstructor;
    private final Field event;
    private final List<Field> itemFields = new ArrayList<>();
    private final List<Field> stateFields;
    private final ModuleLogger log;
    private final AtomicBoolean eligibleSeen = new AtomicBoolean();
    private final AtomicBoolean emptyDate = new AtomicBoolean();
    private final AtomicBoolean inspected = new AtomicBoolean();
    private final AtomicBoolean metadataSeen = new AtomicBoolean();
    private final AtomicBoolean invalidVideoSeen = new AtomicBoolean();

    NativeDateRepair(Method renderer, Class<?> item, Field event, Method getAweme,
                     Method getCreateTime, Method isAd, Constructor<?> stateConstructor,
                     List<Field> stateFields, ModuleLogger log) throws ReflectiveOperationException {
        this.renderer = renderer;
        this.event = event;
        this.getAweme = getAweme;
        this.getCreateTime = getCreateTime;
        this.isAd = isAd;
        this.stateConstructor = stateConstructor;
        this.stateFields = new ArrayList<>(stateFields);
        this.log = log;
        this.itemConstructor = item.getConstructor();
        renderer.setAccessible(true);
        stateConstructor.setAccessible(true);
        for (Field field : stateFields) field.setAccessible(true);
        for (Class<?> type = item; type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (Modifier.isFinal(field.getModifiers())) {
                    throw new IllegalStateException("Cannot safely copy final video item field: " + field.getName());
                }
                field.setAccessible(true);
                itemFields.add(field);
            }
        }
    }

    @Override public Object apply(Object vm, Object previous, Object item, Object result)
            throws ReflectiveOperationException {
        if (inspected.compareAndSet(false, true)) {
            log.i("Video date: first item=" + (item == null ? "null" : item.getClass().getName())
                    + "; source=" + (item == null || !event.getDeclaringClass().isInstance(item) ? "unavailable" : event.get(item))
                    + "; state=" + result.getClass().getName());
        }
        if (item == null || item.getClass() != itemConstructor.getDeclaringClass()
                || !NativeDateTargetDiscovery.RECOMMENDATIONS.equals(event.get(item))) return result;
        Field dateField = stateFields.get(stateFields.size() - 1);
        Object existing = dateField.get(result);
        if (existing instanceof String && !((String) existing).isEmpty()) {
            if (metadataSeen.compareAndSet(false, true)) log.i("Video date: existing metadata kept; length=" + ((String) existing).length());
            return result;
        }
        Object video = getAweme.invoke(item);
        if (video == null || Boolean.TRUE.equals(isAd.invoke(video))
                || ((Number) getCreateTime.invoke(video)).longValue() <= 0) {
            if (invalidVideoSeen.compareAndSet(false, true)) log.i("Video date: skipped absent video, ad or unknown timestamp");
            return result;
        }
        if (eligibleSeen.compareAndSet(false, true)) log.i("Video date: eligible recommendation reached");

        Object detached = itemConstructor.newInstance();
        for (Field field : itemFields) field.set(detached, field.get(item));
        event.set(detached, "personal_homepage");
        Object profileState = renderer.invoke(vm, previous, detached);
        Object date = profileState == null ? null : dateField.get(profileState);
        if (!(date instanceof String) || ((String) date).isEmpty()) {
            if (emptyDate.compareAndSet(false, true)) log.w("Video date: native profile renderer returned no date");
            return result;
        }
        Object[] values = new Object[stateFields.size()];
        for (int i = 0; i < values.length; i++) values[i] = stateFields.get(i).get(result);
        values[values.length - 1] = date;
        return stateConstructor.newInstance(values);
    }
}
