package dev.moduled.videodate;

import android.widget.TextView;
import dev.moduled.api.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Observes native date binding; never changes callback arguments, results or UI. */
final class NativeDateUiProbe {
    private final AtomicLong calls = new AtomicLong();
    private final AtomicBoolean seen = new AtomicBoolean(), failed = new AtomicBoolean();
    private volatile WeakReference<TextView> latest = new WeakReference<>(null);
    private volatile int inputLength = -1;
    private volatile boolean active;
    private HookHandle handle;

    void install(HookApi api, Method callback, Field viewField, ModuleLogger log) {
        viewField.setAccessible(true);
        HookResult result = api.hook(callback, new HookCallback() {
            @Override public void after(HookParam param) {
                if (!active || param.throwable() != null) return;
                calls.incrementAndGet();
                try {
                    Object view = viewField.get(param.arg(0));
                    Object input = param.arg(1);
                    inputLength = input instanceof String ? ((String) input).length() : -1;
                    latest = new WeakReference<>(view instanceof TextView ? (TextView) view : null);
                    if (seen.compareAndSet(false, true)) {
                        log.i("Video date: native date view callback reached; inputLength=" + inputLength);
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    if (failed.compareAndSet(false, true)) log.w("Date view observer failed: " + error);
                }
            }
        });
        if (result == null || !result.isSuccess() || result.handle() == null) {
            throw new IllegalStateException("Date view observer hook unavailable");
        }
        handle = result.handle();
        active = true;
    }

    String summary() {
        TextView view = latest.get();
        return "uiObserverInstalled=" + (active ? 1 : 0) + "; uiCallbacks=" + calls.get() + "; lastInputLength=" + inputLength
                + (view == null ? "; lastBoundDateView=unavailable" : "; lastBoundDateViewTextLength=" + view.length()
                + "; visibility=" + view.getVisibility() + "; shown=" + view.isShown()
                + "; size=" + view.getWidth() + "x" + view.getHeight());
    }

    void close() {
        active = false;
        latest.clear();
        if (handle != null) {
            try { handle.unhook(); } catch (RuntimeException | LinkageError ignored) { }
            handle = null;
        }
    }
}
