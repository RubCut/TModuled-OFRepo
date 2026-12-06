package dev.moduled.videodate;

import static org.junit.Assert.*;

import android.content.Context;
import dev.moduled.api.*;
import java.io.File;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class NativeDateRuntimeTargetsTest {
    @Test public void installsBeforeReadingApkAndRepairsFirstVideoWithRenamedStateFields() throws Exception {
        Fixture f = new Fixture();
        VideoDateModule module = new VideoDateModule();
        module.onLoad(f);
        assertEquals(1, f.hookCount);
        assertNotNull(f.vm.callback);
        Item item = new Item();
        State state = (State) f.vm.paramSync2StateAccept(null, item);
        assertEquals(" · native date", state.z);
        assertEquals("feed title", state.c);
        assertEquals(7, state.b); assertEquals(9, state.a);
        assertSame(f.vm.verify, state.y);
        assertEquals("homepage_hot", item.mEventType);
        assertEquals(1, f.messages.stream().filter(s -> s.contains("state contract verified")).count());
        f.vm.paramSync2StateAccept(null, new Item());
        assertEquals(1, f.messages.stream().filter(s -> s.contains("state contract verified")).count());
        module.onUnload();
        assertEquals(1, f.unhookCount);
        assertNull(((State) f.vm.paramSync2StateAccept(null, new Item())).z);
    }

    @Test public void rejectsAmbiguousRendererAndChangedStateLabels() throws Exception {
        assertThrows(IllegalStateException.class, () -> NativeDateRuntimeTargets.renderer(AmbiguousVm.class, Item.class));
        assertThrows(IllegalStateException.class, () -> NativeDateRuntimeTargets.stateFields(
                WrongState.class.getConstructor(String.class, int.class, int.class, Object.class, String.class), Object.class));
    }

    @Test public void diagnosticUiIsOptInForExistingConfigurations() throws Exception {
        assertFalse(VideoDateModule.diagnostics(null));
        assertFalse(VideoDateModule.diagnostics("enabled=true"));
        assertTrue(VideoDateModule.diagnostics("enabled=true\ndiagnostics=true"));
        assertThrows(IllegalArgumentException.class, () -> VideoDateModule.diagnostics("diagnostics=treu"));
    }

    public interface StateContract { }
    public interface GenericRenderer<S, I> { S paramSync2StateAccept(S previous, I item); }

    public static final class Video {
        public long getCreateTime() { return 123456; }
        public boolean isAd() { return false; }
    }

    public static final class Item {
        public String mEventType = "homepage_hot";
        public Video video = new Video();
        public Item() { }
        public Video getAweme() { return video; }
    }

    public static final class State implements StateContract {
        // Deliberately different declaration order and names from constructor order.
        final String z;
        final int a;
        final Object y;
        final int b;
        final String c;
        public State(String title, int visible, int tablet, Object verify, String date) {
            c = title; b = visible; a = tablet; y = verify; z = date;
        }
        @Override public String toString() {
            return "VideoAuthorInfoState(titleViewText=" + c + ", titleViewVisible=" + b
                    + ", titleViewTabletFollowVisible=" + a + ", titleVerifyInfo=" + y + ", postTimeText=" + z + ")";
        }
    }

    public static final class Vm implements GenericRenderer<StateContract, Item> {
        HookCallback callback;
        final Object verify = new Object();
        @Override public StateContract paramSync2StateAccept(StateContract previous, Item item) {
            boolean hot = "homepage_hot".equals(item.mEventType);
            State raw = new State(hot ? "feed title" : "profile title", hot ? 7 : 0,
                    hot ? 9 : 8, hot ? verify : null, hot ? null : " · native date");
            HookParam param = new HookParam(this, new Object[]{previous, item});
            param.setResult(raw); param.clearImmediateReturn();
            try { callback.after(param); } catch (Throwable failure) { throw new AssertionError(failure); }
            return (StateContract) param.result();
        }
    }

    public static final class AmbiguousVm {
        public StateContract paramSync2StateAccept(StateContract previous, Item item) { return previous; }
        public State paramSync2StateAccept(State previous, Item item) { return previous; }
    }

    public static final class WrongState {
        public WrongState(String title, int visible, int tablet, Object verify, String date) { }
        @Override public String toString() { return "another state"; }
    }

    private static final class Fixture implements ModuleContext, HookApi, ModuleLogger {
        final Vm vm = new Vm();
        final List<String> messages = new ArrayList<>();
        int hookCount, unhookCount;
        @Override public HookResult hook(Member target, HookCallback callback) {
            assertEquals("paramSync2StateAccept", target.getName());
            assertEquals(StateContract.class, ((Method) target).getReturnType());
            hookCount++; vm.callback = callback;
            return HookResult.hooked(new HookHandle() {
                @Override public String targetDescription() { return target.getName(); }
                @Override public boolean unhook() { unhookCount++; return false; }
            });
        }
        @Override public Class<?> findClass(String name, ClassLoader loader) {
            if (name.equals(NativeDateTargetDiscovery.AUTHOR_VM)) return Vm.class;
            if (name.equals(NativeDateTargetDiscovery.ITEM)) return Item.class;
            if (name.equals(NativeDateTargetDiscovery.AWEME)) return Video.class;
            if (name.equals("kotlin.Pair")) return Object.class;
            throw new AssertionError("Unexpected startup class: " + name);
        }
        @Override public Class<?> findClass(String name) { return findClass(name, null); }
        @Override public Context hostContext() { throw new AssertionError("Startup must not read host APKs or attach UI"); }
        @Override public ClassLoader hostClassLoader() { return getClass().getClassLoader(); }
        @Override public ClassLoader moduleClassLoader() { return getClass().getClassLoader(); }
        @Override public String moduleId() { return "dev.moduled.video_date"; }
        @Override public String moduleVersion() { return "1.1.4"; }
        @Override public long moduleVersionCode() { return 6; }
        @Override public int apiVersion() { return 1; }
        @Override public String runtimeVersion() { return "test"; }
        @Override public String processName() { return "com.zhiliaoapp.musically"; }
        @Override public boolean isMainProcess() { return true; }
        @Override public File dataDirectory() { throw new AssertionError("Startup does not need storage"); }
        @Override public ConfigSnapshot config() {
            return new ConfigSnapshot() {
                @Override public String text() { return "enabled=true"; }
                @Override public byte[] bytes() { return text().getBytes(java.nio.charset.StandardCharsets.UTF_8); }
                @Override public String sha256() { return ""; }
                @Override public long generation() { return 1; }
                @Override public boolean isEmpty() { return false; }
            };
        }
        @Override public ModuleLogger log() { return this; }
        @Override public HookApi hooks() { return this; }
        @Override public boolean isAvailable() { return true; }
        @Override public String backendName() { return "fixture"; }
        @Override public void log(Level level, String text) { messages.add(text); }
        @Override public void log(Level level, String text, Throwable failure) { log(level, text); }
        @Override public RestartResult requestRestart(String reason) { throw new AssertionError("Unexpected restart"); }
        @Override public HostInfo host() {
            return new HostInfo() {
                @Override public String packageName() { return processName(); }
                @Override public String versionName() { return "48.1.3"; }
                @Override public long versionCode() { return 1; }
                @Override public String adapterName() { return "fixture"; }
                @Override public String adapterVersion() { return "1"; }
                @Override public boolean adapterSupported() { return true; }
                @Override public String[] primaryAbis() { return new String[]{"arm64-v8a"}; }
            };
        }
    }
}
