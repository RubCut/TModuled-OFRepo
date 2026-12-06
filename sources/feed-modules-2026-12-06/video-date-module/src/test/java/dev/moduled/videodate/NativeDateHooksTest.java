package dev.moduled.videodate;

import static org.junit.Assert.*;

import dev.moduled.api.*;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class NativeDateHooksTest {
    @Test public void preservesHostExceptionsAndNullResults() throws Throwable {
        Fixture f = new Fixture();
        f.install((vm, previous, item, state) -> { fail("must not repair"); return state; });
        HookParam failed = f.call();
        RuntimeException hostError = new RuntimeException("host"); failed.setThrowable(hostError);
        f.callback.after(failed); assertSame(hostError, failed.throwable());
        HookParam empty = f.call(); empty.setResult(null);
        f.callback.after(empty); assertNull(empty.result());
    }

    @Test public void recursionGuardIsClearedAfterRepairFailure() throws Throwable {
        Fixture f = new Fixture(); int[] calls = {0};
        f.install((vm, previous, item, state) -> {
            calls[0]++;
            HookParam nested = f.call(); nested.setResult(state);
            try { f.callback.after(nested); } catch (Throwable error) { throw new AssertionError(error); }
            throw new ReflectiveOperationException("test failure");
        });
        Object original = new Object();
        for (int i = 0; i < 2; i++) {
            HookParam p = f.call(); p.setResult(original); f.callback.after(p);
            assertSame(original, p.result());
        }
        assertEquals(2, calls[0]);
        assertEquals(1, f.messages.stream().filter(s -> s.contains("repair skipped")).count());
    }

    @Test public void unloadDuringRepairDiscardsReplacementAndRetainedCallbacksStayInactive() throws Throwable {
        Fixture f = new Fixture();
        f.install((vm, previous, item, state) -> { f.hooks.close(); return new Object(); });
        Object state = new Object(); HookParam call = f.call(); call.setResult(state);
        f.callback.after(call); assertSame(state, call.result());
        f.callback.after(call); assertSame(state, call.result());
        assertEquals(1, f.unhooks); f.hooks.close(); assertEquals(1, f.unhooks);
    }

    @Test public void rejectsBackendFailureAndLogsSuccessfulSupplyOnce() throws Throwable {
        Fixture rejected = new Fixture(); rejected.reject = true;
        assertThrows(IllegalStateException.class, () -> rejected.install((a,b,c,d) -> d));
        assertEquals(0, rejected.unhooks);
        Fixture f = new Fixture(); Object replacement = new Object();
        f.install((a,b,c,d) -> replacement);
        for (int i = 0; i < 3; i++) {
            HookParam p = f.call(); p.setResult(new Object()); f.callback.after(p);
            assertSame(replacement, p.result());
        }
        assertEquals(1, f.messages.stream().filter(s -> s.contains("renderer reached")).count());
        assertEquals(1, f.messages.stream().filter(s -> s.contains("supplied")).count());
    }

    @Test public void configurationAcceptsEmptyAndBomButRejectsTypos() throws Exception {
        assertTrue(VideoDateModule.enabled(null));
        assertTrue(VideoDateModule.enabled("\uFEFF# enabled=false\nenabled = TRUE\n"));
        assertFalse(VideoDateModule.enabled("enabled=false"));
        assertThrows(IllegalArgumentException.class, () -> VideoDateModule.enabled("enabled=treu"));
    }

    public static Object render(Object state, Object item) { return state; }

    private static final class Fixture implements HookApi, ModuleLogger {
        final NativeDateHooks hooks = new NativeDateHooks();
        final Method renderer = NativeDateHooksTest.class.getMethod("render", Object.class, Object.class);
        final List<String> messages = new ArrayList<>();
        HookCallback callback;
        boolean reject;
        int unhooks;
        Fixture() throws Exception { }
        void install(NativeDateHooks.Repair repair) { hooks.install(this, renderer, repair, this); }
        HookParam call() { return new HookParam(this, new Object[]{new Object(), new Object()}); }
        @Override public HookResult hook(Member target, HookCallback callback) {
            if (reject) return HookResult.failed(HookResult.ERR_BACKEND_FAILURE, "rejected");
            assertEquals(renderer, target); this.callback = callback;
            return HookResult.hooked(new HookHandle() {
                @Override public String targetDescription() { return target.getName(); }
                @Override public boolean unhook() { unhooks++; return false; }
            });
        }
        @Override public void log(Level level, String message) { messages.add(message); }
        @Override public void log(Level level, String message, Throwable error) { log(level, message); }
        @Override public boolean isAvailable() { return true; }
        @Override public String backendName() { return "fixture"; }
        @Override public Class<?> findClass(String name) { return null; }
        @Override public Class<?> findClass(String name, ClassLoader loader) { return null; }
    }
}
