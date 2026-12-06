package dev.moduled.videodate;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Temporary diagnostic UI; the normal date views are never modified here. */
final class DateDiagnosticUi implements Application.ActivityLifecycleCallbacks {
    private final Application app;
    private final DateDiagnosticLog log;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean active = true;
    private Activity activity;
    private TextView button;
    private AlertDialog dialog;

    DateDiagnosticUi(Context context, DateDiagnosticLog log) {
        Context application = context instanceof Application ? context : context.getApplicationContext();
        if (!(application instanceof Application)) throw new IllegalStateException("Application unavailable for report");
        this.app = (Application) application;
        this.log = log;
        app.registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityResumed(Activity current) {
        if (!active || current.isFinishing() || current.isDestroyed()) return;
        try { attach(current); }
        catch (RuntimeException | LinkageError failure) { log.w("Report button unavailable: " + failure); }
    }

    private void attach(Activity current) {
        clear();
        if (!(current.getWindow().getDecorView() instanceof FrameLayout)) return;
        activity = current;
        button = new TextView(current);
        button.setText("Date report 1.1.4");
        button.setTextSize(12);
        button.setTextColor(0xffffffff);
        button.setBackgroundColor(0xe61c1c1e);
        int pad = Math.round(10 * current.getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        button.setElevation(pad);
        button.setOnClickListener(view -> {
            try { showReport(current); }
            catch (RuntimeException | LinkageError failure) { log.w("Report dialog unavailable: " + failure); }
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = pad * 6;
        params.rightMargin = pad;
        ((FrameLayout) current.getWindow().getDecorView()).addView(button, params);
    }

    private void showReport(Activity current) {
        if (!active || current != activity || current.isFinishing() || current.isDestroyed()) return;
        TextView text = new TextView(current);
        text.setText(log.report());
        text.setTextSize(12);
        text.setTextIsSelectable(true);
        int pad = Math.round(16 * current.getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(current);
        scroll.addView(text);
        dialog = new AlertDialog.Builder(current)
                .setTitle("Video date diagnostics")
                .setView(scroll)
                .setPositiveButton("Copy", (window, which) -> {
                    try {
                        ClipboardManager clipboard = (ClipboardManager) current.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Video date report", text.getText()));
                    } catch (RuntimeException | LinkageError failure) { log.w("Report copy unavailable: " + failure); }
                })
                .setNeutralButton("Refresh", null)
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(view -> text.setText(log.report())));
        dialog.show();
    }

    void close() {
        active = false;
        app.unregisterActivityLifecycleCallbacks(this);
        main.post(this::clear);
    }

    private void clear() {
        if (dialog != null) {
            try { dialog.dismiss(); }
            catch (RuntimeException | LinkageError failure) { log.w("Report close failed: " + failure); }
            dialog = null;
        }
        if (button != null && button.getParent() instanceof ViewGroup) {
            try { ((ViewGroup) button.getParent()).removeView(button); }
            catch (RuntimeException | LinkageError failure) { log.w("Report button removal failed: " + failure); }
        }
        button = null;
        activity = null;
    }

    @Override public void onActivityPaused(Activity current) { if (current == activity) clear(); }
    @Override public void onActivityDestroyed(Activity current) { if (current == activity) clear(); }
    @Override public void onActivityCreated(Activity current, Bundle state) { }
    @Override public void onActivityStarted(Activity current) { }
    @Override public void onActivityStopped(Activity current) { }
    @Override public void onActivitySaveInstanceState(Activity current, Bundle state) { }
}
