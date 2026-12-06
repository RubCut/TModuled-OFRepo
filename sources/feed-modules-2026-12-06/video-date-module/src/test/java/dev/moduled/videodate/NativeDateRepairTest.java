package dev.moduled.videodate;

import static org.junit.Assert.*;

import dev.moduled.api.*;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class NativeDateRepairTest {
    @Test public void suppliesVerbatimProfileDateEvenWhenRecommendationPredicateWasInlined() throws Exception {
        Fixture f = new Fixture();
        Item item = new Item();
        item.context = new Object(); item.position = 17;
        State output = f.vm.render(null, item);
        assertEquals(" · native localized date", output.date);
        assertEquals("feed title", output.title);
        assertEquals(7, output.visible); assertEquals(9, output.tabletVisible);
        assertSame(f.vm.verify, output.verify);
        assertEquals("homepage_hot", item.mEventType);
        assertNotSame(item, f.vm.profileItem);
        assertSame(item.video, f.vm.profileItem.video);
        assertSame(item.context, f.vm.profileItem.context);
        assertEquals(17, f.vm.profileItem.position);
        assertEquals(2, f.vm.calls);
    }

    @Test public void skipsProfilesSearchAdsAndUnknownTimestampsAndPreservesExistingMetadata() throws Exception {
        Fixture f = new Fixture();
        for (String source : List.of("personal_homepage", "general_search")) {
            Item item = new Item(); item.mEventType = source;
            assertEquals(" · native localized date", f.vm.render(null, item).date);
        }
        f.vm.profileItem = null;
        Item ad = new Item(); ad.video.ad = true;
        assertNull(f.vm.render(null, ad).date);
        Item undated = new Item(); undated.video.timestamp = 0;
        assertNull(f.vm.render(null, undated).date);
        Item empty = new Item(); empty.video = null;
        assertNull(f.vm.render(null, empty).date);
        f.vm.existing = " · existing native metadata";
        assertEquals(f.vm.existing, f.vm.render(null, new Item()).date);
        assertNull(f.vm.profileItem);
        assertEquals(6, f.vm.calls);
    }

    @Test public void nativeProfileSuppressionAndExceptionsKeepOriginalStateAndNextVideoStillWorks() throws Exception {
        Fixture f = new Fixture(); f.vm.profileDate = "";
        assertNull(f.vm.render(null, new Item()).date);
        f.vm.profileError = true;
        assertNull(f.vm.render(null, new Item()).date);
        f.vm.profileError = false; f.vm.profileDate = " · second video date";
        assertEquals(f.vm.profileDate, f.vm.render(null, new Item()).date);
        assertEquals(6, f.vm.calls);
    }

    @Test public void unloadLeavesSubsequentRecommendationUntouched() throws Exception {
        Fixture f = new Fixture(); f.hooks.close();
        assertNull(f.vm.render(null, new Item()).date);
        assertEquals(1, f.vm.calls);
    }

    public static final class Video {
        long timestamp = 123456;
        boolean ad;
        public long getCreateTime() { return timestamp; }
        public boolean isAd() { return ad; }
    }

    public static final class Item {
        public String mEventType = "homepage_hot";
        public Video video = new Video();
        public Object context;
        public int position;
        public Item() { }
        public Video getAweme() { return video; }
    }

    public static final class State {
        final String title;
        final int visible, tabletVisible;
        final Object verify;
        final String date;
        public State(String title, int visible, int tabletVisible, Object verify, String date) {
            this.title = title; this.visible = visible; this.tabletVisible = tabletVisible;
            this.verify = verify; this.date = date;
        }
    }

    public static final class Vm {
        HookCallback callback;
        int calls;
        final Object verify = new Object();
        String existing;
        String profileDate = " · native localized date";
        boolean profileError;
        Item profileItem;
        public State render(State previous, Item item) {
            calls++;
            // No separate predicate call: models an AOT-inlined recommendation check.
            boolean hot = "homepage_hot".equals(item.mEventType);
            if (!hot) { profileItem = item; if (profileError) throw new IllegalStateException("profile failed"); }
            State nativeState = new State(hot ? "feed title" : "profile title", hot ? 7 : 0,
                    hot ? 9 : 8, hot ? verify : null, hot ? existing : profileDate);
            HookParam param = new HookParam(this, new Object[]{previous, item});
            param.setResult(nativeState); param.clearImmediateReturn();
            try { callback.after(param); } catch (Throwable error) { throw new AssertionError(error); }
            return (State) param.result();
        }
    }

    private static final class Fixture implements HookApi, ModuleLogger {
        final Vm vm = new Vm();
        final NativeDateHooks hooks = new NativeDateHooks();
        Fixture() throws Exception {
            Method renderer = Vm.class.getMethod("render", State.class, Item.class);
            List<Field> fields = new ArrayList<>();
            for (String name : List.of("title", "visible", "tabletVisible", "verify", "date")) {
                fields.add(State.class.getDeclaredField(name));
            }
            NativeDateRepair repair = new NativeDateRepair(renderer, Item.class, Item.class.getField("mEventType"),
                    Item.class.getMethod("getAweme"), Video.class.getMethod("getCreateTime"),
                    Video.class.getMethod("isAd"), State.class.getConstructor(
                    String.class, int.class, int.class, Object.class, String.class), fields, this);
            hooks.install(this, renderer, repair, this);
        }
        @Override public HookResult hook(Member target, HookCallback callback) {
            vm.callback = callback;
            return HookResult.hooked(new HookHandle() {
                @Override public String targetDescription() { return target.getName(); }
                @Override public boolean unhook() { return false; }
            });
        }
        @Override public void log(Level level, String message) { }
        @Override public void log(Level level, String message, Throwable error) { }
        @Override public boolean isAvailable() { return true; }
        @Override public String backendName() { return "fixture"; }
        @Override public Class<?> findClass(String name) { return null; }
        @Override public Class<?> findClass(String name, ClassLoader loader) { return null; }
    }
}
