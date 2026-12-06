package dev.moduled.garland;

import static org.junit.Assert.*;

import android.view.View;
import android.view.ViewGroup;
import org.junit.Test;

public class FeedTargetsTest {
    @Test public void resolvesRenamedBindAndPlayerBySignature() throws Exception {
        FeedTargets targets = FeedTargets.inspect(Base.class, Cell.class, Item.class, Post.class);
        assertEquals("renamedBind", targets.bind.getName());
        assertEquals("renamedMediaBind", targets.mediaBind.getName());
        assertEquals("renamedItem", targets.currentItem.getName());
        assertEquals("renamedPlayer", targets.player.getName());
    }

    @Test public void rejectsAmbiguousBind() {
        assertThrows(IllegalStateException.class,
                () -> FeedTargets.inspect(AmbiguousBase.class, AmbiguousCell.class, Item.class, Post.class));
    }

    @Test public void rejectsAmbiguousPlayerContainer() {
        assertThrows(IllegalStateException.class,
                () -> FeedTargets.inspect(Base.class, AmbiguousPlayer.class, Item.class, Post.class));
    }

    @Test public void rejectsAmbiguousMediaBindAndCurrentItem() {
        IllegalStateException bind = assertThrows(IllegalStateException.class,
                () -> FeedTargets.inspect(Base.class, AmbiguousMedia.class, Item.class, Post.class));
        assertTrue(bind.getMessage().contains("Ambiguous TikTok garland target"));
        IllegalStateException item = assertThrows(IllegalStateException.class,
                () -> FeedTargets.inspect(AmbiguousItems.class, ItemCell.class, Item.class, Post.class));
        assertTrue(item.getMessage().contains("Ambiguous TikTok current item"));
    }

    @Test public void checksPhotoCellInheritance() throws Exception {
        FeedTargets targets = FeedTargets.inspect(Base.class, Cell.class, Item.class, Post.class, PhotoCell.class);
        assertSame(PhotoCell.class, targets.photos);
        assertThrows(IllegalStateException.class,
                () -> FeedTargets.inspect(Base.class, Cell.class, Item.class, Post.class, Item.class));
    }

    @Test public void photoPagerSignatureMustBeCompleteAndInstanceBased() {
        assertTrue(PhotoLayers.isPagerType(PhotoPagerApi.class));
        assertFalse(PhotoLayers.isPagerType(Item.class));
        assertFalse(PhotoLayers.isPagerType(StaticPhotoPagerApi.class));
    }

    public static class Item { public String getEventType() { return "homepage_hot"; } }
    public static class Post { }
    public static class Base {
        private Item renamedItem;
        public final void renamedBind(int index, Item item) { }
        public View getContainerView() { return null; }
    }
    public static class Cell extends Base {
        public void renamedMediaBind(Post post, int position, boolean partial) { }
        public final ViewGroup renamedPlayer() { return null; }
        public View getVideoView() { return null; }
        public String getEventType() { return "homepage_hot"; }
        public void unBind() { }
        public void onDestroyView() { }
    }
    public static class AmbiguousBase {
        public final void first(int index, Item item) { }
        public final void second(int index, Item item) { }
    }
    public static class PhotoCell extends Cell { }
    public static class PhotoPagerApi {
        public boolean getOnFYP() { return false; }
        public void setOnFYP(boolean value) { }
        public String getEnterFrom() { return ""; }
    }
    public static class StaticPhotoPagerApi {
        public static boolean getOnFYP() { return false; }
        public void setOnFYP(boolean value) { }
        public String getEnterFrom() { return ""; }
    }
    public static class AmbiguousCell extends AmbiguousBase { }
    public static class AmbiguousMedia extends Base {
        public void first(Post post, int position, boolean partial) { }
        public void second(Post post, int position, boolean partial) { }
    }
    public static class AmbiguousItems {
        Item first, second;
        public final void bind(int position, Item item) { }
    }
    public static class ItemCell extends AmbiguousItems {
        public void renamedMediaBind(Post post, int position, boolean partial) { }
    }
    public static class AmbiguousPlayer extends Base {
        public void renamedMediaBind(Post post, int position, boolean partial) { }
        public final ViewGroup first() { return null; }
        public final ViewGroup second() { return null; }
    }
}
