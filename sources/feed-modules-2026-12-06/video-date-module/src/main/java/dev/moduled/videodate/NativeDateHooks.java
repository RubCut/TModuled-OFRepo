package dev.moduled.videodate;

import dev.moduled.api.HookApi;
import dev.moduled.api.HookCallback;
import dev.moduled.api.HookHandle;
import dev.moduled.api.HookParam;
import dev.moduled.api.HookResult;
import dev.moduled.api.ModuleLogger;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Repairs the returned state without relying on hookable calls to a tiny predicate. */
final class NativeDateHooks {
    interface Repair {
        Object apply(Object vm, Object previous, Object item, Object result) throws ReflectiveOperationException;
    }

    private final ThreadLocal<Boolean> repairing = new ThreadLocal<>();
    private final AtomicBoolean seen = new AtomicBoolean();
    private final AtomicBoolean applied = new AtomicBoolean();
    private final AtomicBoolean failed = new AtomicBoolean();
    private final AtomicLong calls = new AtomicLong(), changes = new AtomicLong(), errors = new AtomicLong();
    private volatile boolean active;
    private HookHandle handle;

    void install(HookApi api, Method renderer, Repair repair, ModuleLogger log) {
        HookResult result = api.hook(renderer, new HookCallback() {
            @Override public void after(HookParam param) {
                if (!active || Boolean.TRUE.equals(repairing.get())) return;
                calls.incrementAndGet();
                if (param.throwable() != null || param.result() == null) return;
                if (seen.compareAndSet(false, true)) log.i("Video date: native author renderer reached");
                repairing.set(true);
                try {
                    Object replacement = repair.apply(param.thisObject(), param.arg(0), param.arg(1), param.result());
                    if (active && replacement != null && replacement != param.result()) {
                        param.setResult(replacement);
                        changes.incrementAndGet();
                        if (applied.compareAndSet(false, true)) {
                            log.i("Video date: native profile date supplied to recommendation state");
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    errors.incrementAndGet();
                    if (failed.compareAndSet(false, true)) {
                        Throwable cause = failure;
                        while (cause instanceof InvocationTargetException && cause.getCause() != null) {
                            cause = cause.getCause();
                        }
                        log.w("Video date: state repair skipped: " + cause.getClass().getSimpleName()
                                + ": " + cause.getMessage());
                    }
                } finally {
                    repairing.remove();
                }
            }
        });
        if (result == null || !result.isSuccess() || result.handle() == null) {
            throw new IllegalStateException("Native video date hook failed: "
                    + (result == null ? "no result" : result.errorCode() + ": " + result.message()));
        }
        handle = result.handle();
        active = true;
    }

    String summary() {
        return "rendererHookInstalled=" + (active ? 1 : 0) + "; rendererCalls=" + calls.get()
                + "; datesSupplied=" + changes.get() + "; repairErrors=" + errors.get();
    }

    void close() {
        active = false;
        if (handle != null) {
            try { handle.unhook(); }
            catch (RuntimeException | LinkageError ignored) { }
            handle = null;
        }
        // An in-flight reflective render keeps its recursion guard until finally.
    }
}
