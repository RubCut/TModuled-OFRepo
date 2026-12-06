package dev.moduled.garland;

import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import dev.moduled.api.ModuleLogger;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/** Owns decorations inside recommendation media layers, never a window overlay. */
public final class GarlandController implements AutoCloseable {
    private final FeedTargets targets;
    private final ModuleLogger log;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Object, Binding> bindings = new WeakHashMap<>();
    private final PhotoLayers photoLayers = new PhotoLayers();
    private volatile boolean active = true;
    private boolean reportedVideo, reportedPhoto, reportedWaiting, reportedFailure;
    private int reportedBinds;
    private boolean drawnVideo, drawnPhoto;

    public GarlandController(FeedTargets targets, ModuleLogger log) {
        this.targets = targets;
        this.log = log;
    }

    public void bind(Object holder, Object item) {
        if (!active || !targets.cell.isInstance(holder)) return;
        onMain(() -> bindNow(holder, item, 1, "itemBind"));
    }

    public void bindCurrent(Object holder) {
        if (!active || !targets.cell.isInstance(holder)) return;
        onMain(() -> {
            if (!active) return;
            try {
                bindNow(holder, targets.currentItem.get(holder), 2, "mediaBind");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                removeNow(holder);
                report(failure);
            }
        });
    }

    private void bindNow(Object holder, Object item, int source, String sourceName) {
        if (!active) return;
        removeNow(holder);
        try {
            Object cellEvent = targets.cellEvent.invoke(holder);
            Object itemEvent = item == null ? null : targets.itemEvent.invoke(item);
            if ((reportedBinds & source) == 0) {
                reportedBinds |= source;
                log.i("Christmas garland: bind callback; source=" + sourceName
                        + "; cellEvent=" + cellEvent + "; itemEvent=" + itemEvent
                        + "; holder=" + holder.getClass().getName());
            }
            if (!recommendations(itemEvent) || !recommendations(cellEvent)) return;
            Object root = targets.root.invoke(holder);
            if (!(root instanceof View)) return;
            Binding binding = new Binding(holder, (View) root);
            bindings.put(holder, binding);
            if (!binding.attach()) {
                ((View) root).getViewTreeObserver().addOnGlobalLayoutListener(binding);
                binding.waiting = true;
                if (!reportedWaiting) {
                    reportedWaiting = true;
                    log.i("Christmas garland: homepage_hot cell bound; waiting for media layout; holder="
                            + holder.getClass().getName());
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            removeNow(holder);
            report(failure);
        }
    }

    public void remove(Object holder) { onMain(() -> removeNow(holder)); }

    private void removeNow(Object holder) {
        Binding binding = bindings.remove(holder);
        if (binding != null) binding.remove();
    }

    public static boolean recommendations(Object event) { return "homepage_hot".equals(event); }

    private void onMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) action.run();
        else main.post(action);
    }

    private void report(Throwable failure) {
        if (reportedFailure) return;
        reportedFailure = true;
        log.w("Christmas garland: media layer unavailable; " + failure.getClass().getSimpleName()
                + ": " + failure.getMessage());
    }

    @Override public void close() {
        active = false;
        main.removeCallbacksAndMessages(null);
        onMain(() -> {
            for (Binding binding : new ArrayList<>(bindings.values())) binding.remove();
            bindings.clear();
        });
    }

    private final class Binding implements ViewTreeObserver.OnGlobalLayoutListener {
        final WeakReference<Object> holder;
        final WeakReference<View> root;
        WeakReference<GarlandView> decoration = new WeakReference<>(null);
        boolean waiting;

        Binding(Object holder, View root) {
            this.holder = new WeakReference<>(holder);
            this.root = new WeakReference<>(root);
        }

        boolean attach() throws ReflectiveOperationException {
            if (decoration.get() != null) return true;
            Object cell = holder.get();
            View cellRoot = root.get();
            if (!active || cell == null || cellRoot == null
                    || !recommendations(targets.cellEvent.invoke(cell))) {
                remove();
                return true;
            }
            boolean photo = targets.photos != null && targets.photos.isInstance(cell);
            ViewGroup layer;
            int index;
            float mediaZ = 0;
            if (photo) {
                ViewGroup pager = photoLayers.findPager(cellRoot);
                if (pager == null || !(pager.getParent() instanceof ViewGroup)) return false;
                layer = (ViewGroup) pager.getParent();
                // The carousel's own controls are siblings AFTER the pager. Insert
                // immediately after the pager, NOT at the end or inside a photo page.
                if (!PhotoLayers.supportsLayer(layer) || layer != cellRoot && !descendant(layer, cellRoot)) return false;
                index = layer.indexOfChild(pager) + 1;
                mediaZ = pager.getZ();
            } else {
                Object player = targets.player.invoke(cell);
                Object video = targets.video.invoke(cell);
                // The player container is below the cell's native controls.
                if (!(player instanceof FrameLayout) || !(video instanceof View)) return false;
                layer = (FrameLayout) player;
                // Some TikTok configurations share a SurfaceView behind feed cells.
                if (layer == cellRoot || !descendant(layer, cellRoot)
                        || !descendant((View) video, layer) && !(video instanceof SurfaceView)) return false;
                index = layer.getChildCount();
                for (int i = 0; i < index; i++) mediaZ = Math.max(mediaZ, layer.getChildAt(i).getZ());
            }

            GarlandView lights = new GarlandView(layer.getContext(), () -> {
                if (!active || (photo ? drawnPhoto : drawnVideo)) return;
                if (photo) drawnPhoto = true;
                else drawnVideo = true;
                log.i("Christmas garland: firstDraw; media=" + (photo ? "photo" : "video")
                        + "; layer=" + layer.getClass().getName() + "; size=" + layer.getWidth() + "x" + layer.getHeight()
                        + "; shown=" + layer.isShown());
            });
            // Host ConstraintSets may require an ID for every child when cloning.
            lights.setId(View.generateViewId());
            int height = Math.round(GarlandView.HEIGHT_DP * layer.getResources().getDisplayMetrics().density);
            // ConstraintLayout converts generic params to its own params: the
            // unconstrained fixed-height child starts at the top, width MATCH_PARENT.
            ViewGroup.LayoutParams params = layer instanceof FrameLayout
                    ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height,
                            Gravity.TOP | Gravity.FILL_HORIZONTAL)
                    : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
            lights.setZ(mediaZ);
            layer.addView(lights, index, params);
            decoration = new WeakReference<>(lights);
            stopWaiting();
            if (photo ? !reportedPhoto : !reportedVideo) {
                if (photo) reportedPhoto = true;
                else reportedVideo = true;
                log.i("Christmas garland: homepage_hot; " + (photo ? "photo" : "video") + " < garland < native UI; layer="
                        + layer.getClass().getName());
            }
            return true;
        }

        @Override public void onGlobalLayout() {
            try { attach(); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                remove();
                report(failure);
            }
        }

        void stopWaiting() {
            View view = root.get();
            if (waiting && view != null && view.getViewTreeObserver().isAlive()) {
                view.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            }
            waiting = false;
        }

        void remove() {
            stopWaiting();
            GarlandView lights = decoration.get();
            if (lights != null && lights.getParent() instanceof ViewGroup) {
                ((ViewGroup) lights.getParent()).removeView(lights);
            }
            decoration.clear();
        }
    }

    private static boolean descendant(View child, View ancestor) {
        for (ViewParent parent = child.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent == ancestor) return true;
        }
        return false;
    }
}
