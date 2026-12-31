package dev.ytmlyrics.hook;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;

/** A non-modal status strip owned only by the resumed host window. All methods run on the UI thread. */
final class AdaptationUi implements Application.ActivityLifecycleCallbacks {
    private final Application app;
    private WeakReference<Activity> current = new WeakReference<>(null);
    private Runnable onVisible;
    private View strip;
    private TextView status;
    private ProgressBar indicator;
    private HostDiscovery.Stage stage;
    private int done, total;
    private boolean finished;

    AdaptationUi(Application app) {
        this.app = app;
        app.registerActivityLifecycleCallbacks(this);
    }

    void whenVisible(Runnable start) {
        onVisible = start;
        showIfNeeded();
    }

    Activity foreground() {
        Activity activity = current.get();
        return activity == null || activity.isFinishing() || activity.isDestroyed() ? null : activity;
    }

    @Override public void onActivityResumed(Activity activity) {
        remove();
        current = new WeakReference<>(activity);
        showIfNeeded();
    }

    @Override public void onActivityPaused(Activity activity) {
        if (activity != current.get()) return;
        remove();
        current.clear();
    }

    @Override public void onActivityDestroyed(Activity activity) { onActivityPaused(activity); }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) { onActivityPaused(activity); }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle out) {}

    private void showIfNeeded() {
        Activity activity = foreground();
        if (finished || activity == null) return;
        if (onVisible != null) {
            Runnable start = onVisible;
            onVisible = null;
            stage = HostDiscovery.Stage.ENTRY;
            start.run();
        }
        if (stage == null) return;
        try {
            if (strip == null) attach(activity);
            update();
        } catch (RuntimeException | LinkageError e) {
            remove(); // The scan and the host activity must survive a nonstandard window.
        }
    }

    void progress(HostDiscovery.Stage stage, int done, int total) {
        this.stage = stage;
        this.done = done;
        this.total = total;
        showIfNeeded();
    }

    @SuppressLint("SetTextI18n")
    private void attach(Activity activity) {
        if (!(activity.getWindow().getDecorView() instanceof FrameLayout decor)) return;
        float dp = activity.getResources().getDisplayMetrics().density;
        int margin = Math.round(16 * dp), padding = Math.round(14 * dp);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(margin, padding, margin, padding);
        box.setElevation(12 * dp);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xf5252529);
        background.setCornerRadius(18 * dp);
        box.setBackground(background);
        TextView title = new TextView(activity);
        title.setText("正在适配歌词");
        title.setTextSize(16);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        box.addView(title);
        status = new TextView(activity);
        status.setTextColor(0xffd2d2d6);
        status.setTextSize(13);
        status.setPadding(0, Math.round(3 * dp), 0, Math.round(8 * dp));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(status);
        indicator = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        ColorStateList accent = ColorStateList.valueOf(0xffff5364);
        indicator.setIndeterminateTintList(accent);
        indicator.setProgressTintList(accent);
        indicator.setProgressBackgroundTintList(ColorStateList.valueOf(0xff555559));
        box.addView(indicator, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(4, Math.round(5 * dp)));
        var params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.setMargins(margin, margin, margin, 0);
        box.setOnApplyWindowInsetsListener((v, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setTranslationY(bars.top);
            return insets;
        });
        strip = box;
        decor.addView(box, params);
        box.requestApplyInsets();
    }

    @SuppressLint("SetTextI18n")
    private void update() {
        if (indicator == null) return;
        String label = switch (stage) {
            case ENTRY -> "查找入口";
            case PANEL -> "检查面板";
            case ACTIONS -> "检查歌词按钮";
            case PLAYBACK -> "检查播放类型和队列";
            case VERIFY -> "验证结果";
        };
        status.setText(total > 0 ? label + "  ·  " + done + " / " + total : label);
        indicator.setIndeterminate(total == 0);
        if (total > 0) { indicator.setMax(total); indicator.setProgress(done); }
    }

    private void remove() {
        try {
            if (strip != null && strip.getParent() instanceof ViewGroup parent) parent.removeView(strip);
        } catch (RuntimeException ignored) {
            // The host window may already be detaching.
        } finally {
            strip = status = null;
            indicator = null;
        }
    }

    void finish(String notice) {
        finished = true;
        onVisible = null;
        remove();
        app.unregisterActivityLifecycleCallbacks(this);
        if (notice != null && foreground() != null) {
            try { Toast.makeText(app, notice, Toast.LENGTH_LONG).show(); }
            catch (RuntimeException ignored) {}
        }
        current.clear();
    }
}
