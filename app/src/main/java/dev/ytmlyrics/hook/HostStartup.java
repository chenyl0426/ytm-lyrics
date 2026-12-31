package dev.ytmlyrics.hook;

import android.app.Activity;
import android.app.Application;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import dev.ytmlyrics.BuildConfig;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

/** One startup per host process. Only foreground window work is posted to the main looper. */
final class HostStartup implements HostDiscovery.Progress {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Application app;
    private final File module;
    private final AdaptationUi ui;
    private final ClassLoader loader;
    private final HostResolver.Journal journal;
    private final Function<HostProfile, ModernPlayerAdapter> install;
    private final BooleanSupplier idle;

    HostStartup(Application app, String modulePath, ClassLoader loader, HostResolver.Journal journal,
                Function<HostProfile, ModernPlayerAdapter> install, BooleanSupplier idle) {
        this.app = app;
        this.module = new File(modulePath);
        this.loader = loader;
        this.journal = journal;
        this.install = install;
        this.idle = idle;
        ui = new AdaptationUi(app);
    }

    private record Installation(List<File> files, String identity) {}

    private Installation installation() throws IOException {
        try {
            var pkg = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            var info = pkg.applicationInfo;
            if (info == null || info.sourceDir == null || !info.sourceDir.equals(app.getApplicationInfo().sourceDir))
                throw new IOException("Stale host context");
            List<File> apks = new ArrayList<>();
            apks.add(new File(info.sourceDir));
            if (info.splitSourceDirs != null) for (String split : info.splitSourceDirs) apks.add(new File(split));
            for (File apk : apks) if (!apk.isFile()) throw new IOException("Missing installed APK");
            String identity = HostCache.identity(pkg.packageName, pkg.getLongVersionCode(), pkg.lastUpdateTime,
                    apks, BuildConfig.VERSION_CODE, module);
            return new Installation(List.copyOf(apks), identity);
        } catch (PackageManager.NameNotFoundException e) { throw new IOException(e); }
    }

    void start() {
        background(() -> {
            Installation installed = installation();
            HostCache cache = new HostCache(app.getNoBackupFilesDir(), installed.identity);
            var resolver = new HostResolver(cache, new HostChecks(loader, this)::validate,
                    () -> installed.identity.equals(installation().identity), journal);
            HostResolver.Result cached = resolver.cached();
            if (cached != null) {
                if (cached.profile() != null) apply(cached.profile(), "cache");
                main.post(() -> ui.finish(null));
                return;
            }
            // A playback service may launch the process without a window. Postpone expensive work
            // until there is an activity to show progress in, without blocking Application.onCreate.
            main.post(() -> ui.whenVisible(() -> background(() -> scan(installed, resolver))));
        });
    }

    private void scan(Installation installed, HostResolver resolver) throws IOException, ReflectiveOperationException {
        Thread.currentThread().setPriority(Thread.NORM_PRIORITY - 1);
        HostResolver.Result result = resolver.discover(() -> HostDiscovery.scan(installed.files, this), this);
        if (result.profile() == null) {
            main.post(() -> ui.finish("暂未识别此版播放器，已保留原生歌词"));
            return;
        }
        ModernPlayerAdapter adapter = apply(result.profile(), "scan");
        main.post(() -> finish(resolver, result, adapter));
    }

    private ModernPlayerAdapter apply(HostProfile profile, String source) {
        journal.event(PROFILE_SELECTED, "auto " + source + " open=" + (profile.panelOpenFlags() ? 4 : 2), null);
        ModernPlayerAdapter adapter = install.apply(profile);
        if (adapter != null) journal.event(ADAPT_APPLIED, source, null);
        return adapter;
    }

    private interface Job { void run() throws IOException, ReflectiveOperationException; }

    private void background(Job job) {
        Thread worker = new Thread(() -> {
            try { job.run(); }
            catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError | OutOfMemoryError error) {
                journal.event(ADAPT_FAILED, null, error);
                main.post(() -> ui.finish("歌词适配未完成，已保留原生播放器"));
            }
        }, "ytm-lyrics-adaptation");
        worker.setDaemon(true);
        worker.start();
    }

    @Override public void stage(HostDiscovery.Stage stage, int done, int total) {
        if (done == 0) journal.event(ADAPT_STAGE, stage.name(), null);
        main.post(() -> ui.progress(stage, done, total));
    }

    @Override public void skipped(String feature, String reason) {
        journal.event(ADAPT_SKIPPED, feature + " " + reason, null);
    }

    private void finish(HostResolver resolver, HostResolver.Result result, ModernPlayerAdapter adapter) {
        Activity activity = ui.foreground();
        if (adapter == null) { ui.finish("歌词面板未能启用，已保留原生入口"); return; }
        if (activity == null || result.profile().protocol() == null || !missedAction(activity, adapter)) {
            ui.finish(null);
            return;
        }
        if (!result.saved() || !mayRefresh(activity)) { defer(); return; }
        // Check again after the durable, atomic one-shot claim. Never kill the process, schedule
        // a relaunch or wait for playback to stop to trigger a surprise restart later.
        background(() -> {
            boolean claimed = resolver.claimRefresh(result);
            main.post(() -> {
                if (ui.foreground() != activity || !missedAction(activity, adapter)) { ui.finish(null); return; }
                if (!claimed || !mayRefresh(activity)) { defer(); return; }
                try {
                    journal.event(ADAPT_REFRESH, "activity", null);
                    activity.recreate();
                    ui.finish(null);
                } catch (RuntimeException | LinkageError e) {
                    journal.event(ADAPT_DEFERRED, "recreate_failed", e);
                    ui.finish("歌词适配已保存，请手动重开 YouTube Music");
                }
            });
        });
    }

    private boolean missedAction(Activity activity, ModernPlayerAdapter adapter) {
        try {
            int id = HostResources.id(activity, "id", "video_action_bar");
            View bar = id == 0 ? null : activity.findViewById(id);
            return bar instanceof ViewGroup group && group.isShown() && adapter.pendingAction(group);
        } catch (RuntimeException | LinkageError ignored) { return false; }
    }

    private boolean mayRefresh(Activity activity) {
        try {
            AudioManager audio = app.getSystemService(AudioManager.class);
            return audio != null && PlaybackGuard.mayRefresh(activity == ui.foreground(), activity.hasWindowFocus(),
                    activity.isChangingConfigurations(), activity.isInPictureInPictureMode(), audio.isMusicActive(), idle.getAsBoolean());
        } catch (RuntimeException | LinkageError ignored) { return false; }
    }

    private void defer() {
        journal.event(ADAPT_DEFERRED, "manual", null);
        ui.finish("歌词适配完成，如按钮未生效可手动重开 YouTube Music");
    }
}
