package dev.ytmlyrics.hook;

import android.app.Application;
import android.app.Instrumentation;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import dev.ytmlyrics.BuildConfig;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

public final class LyricsModule extends XposedModule {
    private static final String TARGET = "com.google.android.apps.youtube.music";
    private static final String TABS = "com.google.android.apps.youtube.music.ui.tabs.TabbedView";
    private static final String LOADING = "com.google.android.apps.youtube.music.ui.components.loading.LoadingFrameLayout";
    private volatile LyricsRuntime runtime;
    private final AtomicBoolean started = new AtomicBoolean();
    private final PlaybackGuard<MediaSession> states = new PlaybackGuard<>();
    private WeakReference<MediaSession> latest = new WeakReference<>(null);
    private long metadataGeneration, playbackGeneration;
    private boolean installed;
    private String processName;
    private boolean missingTabLogged;
    private DiagnosticJournal diagnostics;

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        report("framework=" + getFrameworkName() + " " + getFrameworkVersion() + ", api=" + getApiVersion(), null);
    }
    @Override public void onPackageReady(PackageReadyParam param) {
        if (!TARGET.equals(param.getPackageName()) || !TARGET.equals(processName) || installed) return;
        installed = true;
        if (BuildConfig.DEBUG) diagnostics = DevDiagnostics.create(this);
        diagnostic(PACKAGE_READY, "module=" + BuildConfig.VERSION_NAME + " xposedApi=" + getApiVersion(), null);
        ClassLoader loader = param.getClassLoader();
        if (!installMediaHooks()) return;
        try {
            // This bootstrap is required in both Release and Debug. onPackageReady runs before
            // there is a Context, and we must register lifecycle callbacks before the first window.
            hook(Instrumentation.class.getMethod("callApplicationOnCreate", Application.class)).intercept(chain -> {
                try {
                    if (chain.getArg(0) instanceof Application app && TARGET.equals(app.getPackageName())
                            && started.compareAndSet(false, true)) start(app, loader);
                } catch (RuntimeException | LinkageError error) {
                    diagnostic(ADAPT_FAILED, "startup", error);
                    report("无法启动歌词适配，保留原生播放器", null);
                }
                return chain.proceed();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            report("无法监听宿主启动，尝试原有接口探测", error);
            HostProfile known = HostProfile.detect(loader, diagnostics);
            if (known != null) install(loader, known);
        }
    }

    private void start(Application app, ClassLoader loader) {
        if (diagnostics != null) {
            try { diagnostics.start(new DevDiagnostics(app)); }
            catch (RuntimeException error) { report("无法建立开发版诊断日志", error); }
        }
        try {
            var info = app.getPackageManager().getPackageInfo(TARGET, 0);
            diagnostic(HOST_CONTEXT, "versionCode=" + info.getLongVersionCode()
                    + " sdk=" + android.os.Build.VERSION.SDK_INT, null);
            HostProfile known = HostProfile.detect(loader, diagnostics, info.versionName == null ? "" : info.versionName,
                    info.getLongVersionCode());
            if (known != null) { install(loader, known); return; }
        } catch (android.content.pm.PackageManager.NameNotFoundException error) {
            diagnostic(ADAPT_FAILED, "package", error);
        }
        new HostStartup(app, getModuleApplicationInfo().sourceDir, loader, this::adaptationEvent,
                profile -> install(loader, profile), states::idle).start();
    }

    private void adaptationEvent(DiagnosticJournal.Event event, String detail, Throwable error) {
        diagnostic(event, detail, error);
        if (event != ADAPT_STAGE) report(event.name() + (detail == null ? "" : " " + detail)
                + (error == null ? "" : " " + error.getClass().getSimpleName()), null);
    }

    private boolean installMediaHooks() {
        try {
            hook(MediaSession.class.getDeclaredMethod("setMetadata", MediaMetadata.class)).intercept(chain -> {
                Object result = chain.proceed();
                MediaSession session = (MediaSession) chain.getThisObject();
                synchronized (states) {
                    states.metadata(session);
                    metadataGeneration++;
                    if (runtime == null) latest = new WeakReference<>(session);
                    else runtime.metadata(session, (MediaMetadata) chain.getArg(0));
                }
                return result;
            });
            hook(MediaSession.class.getDeclaredMethod("setPlaybackState", PlaybackState.class)).intercept(chain -> {
                Object result = chain.proceed();
                MediaSession session = (MediaSession) chain.getThisObject();
                PlaybackState state = (PlaybackState) chain.getArg(0);
                synchronized (states) {
                    states.state(session, state == null ? -1 : state.getState());
                    playbackGeneration++;
                    if (runtime == null) latest = new WeakReference<>(session);
                    else runtime.playback(session, state);
                }
                return result;
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            diagnostic(MEDIA_HOOKS_FAILED, null, error);
            report("媒体会话 Hook 初始化失败", error);
            return false;
        }
    }

    private ModernPlayerAdapter install(ClassLoader loader, HostProfile profile) {
        MediaSession session;
        long metadataAtStart, playbackAtStart;
        LyricsRuntime active = new LyricsRuntime(this::report, getModuleApplicationInfo().sourceDir, diagnostics);
        synchronized (states) {
            if (runtime != null) return null;
            runtime = active;
            session = latest.get();
            latest.clear();
            metadataAtStart = metadataGeneration;
            playbackAtStart = playbackGeneration;
        }
        // Never hold the media callback lock across Binder calls. A song change during
        // discovery must win over the snapshot we are about to replay.
        if (session != null) {
            try {
                var controller = session.getController();
                var metadata = controller.getMetadata();
                var playback = controller.getPlaybackState();
                synchronized (states) {
                    if (metadataAtStart == metadataGeneration) {
                        active.metadata(session, metadata);
                        if (playbackAtStart == playbackGeneration) active.playback(session, playback);
                    }
                }
            } catch (RuntimeException error) { diagnostic(FEATURE_FAILED, "current_session", error); }
        }
        var modern = new ModernPlayerAdapter(this, runtime, this::report, profile, diagnostics);
        boolean modernInstalled = installPart("modern lyrics", () -> modern.install(loader));
        if (profile.tabs() != null) installPart("legacy lyrics", () -> installTabs(loader, profile));
        HostPlaybackProfile playback = profile.playback();
        if (playback != null && playback.reader() != null)
            installPart("playback type", () -> new PlaybackTypeAdapter(this,this::report).install(loader, profile));
        if (playback != null && playback.queue() != null)
            installPart("playlist preload", () -> new QueueAdapter(this,runtime,this::report).install(loader, profile));
        return modernInstalled ? modern : null;
    }

    private void diagnostic(DiagnosticJournal.Event event, String detail, Throwable error) {
        if (diagnostics != null) diagnostics.event(event, detail, error);
    }
    private interface Install { void run() throws ReflectiveOperationException; }
    private boolean installPart(String name, Install install) {
        try { install.run(); diagnostic(FEATURE_INSTALLED, name, null); return true; }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            diagnostic(FEATURE_FAILED, name, error);
            report(name + " 不可用，其余功能不受影响", error);
            return false;
        }
    }
    private void installTabs(ClassLoader loader, HostProfile profile) throws ReflectiveOperationException {
        Class<?> tabs = Class.forName(TABS, false, loader);
        // Supply the replacement content before the host constructs its immutable pager entry.
        hook(tabs.getDeclaredMethod(profile.tabs().create(), Class.forName(profile.tabs().model(), false, loader), View.class, View.class))
                .intercept(chain -> {
                    Object[] args=chain.getArgs().toArray();
                    try {
                        ViewGroup tabView=(ViewGroup)chain.getThisObject();
                        if(HostResources.named(tabView, "bottom_sheet_tabbed_view") && args[2] instanceof ViewGroup root
                                && isLyricsTab(args[0], tabView, profile)) {
                            diagnostic(LEGACY_BODY, null, null);
                            var replacement=runtime.attach(root);
                            if(replacement!=null){args[2]=replacement;diagnostic(BODY_MOUNTED,"legacy",null);}
                        }
                    } catch(ReflectiveOperationException|RuntimeException error) {
                        diagnostic(BODY_FAILED,"legacy",error);
                        report("旧歌词正文替换失败，保留原生入口",error);
                    }
                    return chain.proceed(args);
                });
        HostProfile.Navigation nav = profile.tabs().navigation();
        if (nav != null) hook(tabs.getDeclaredMethod(nav.select(), int.class)).intercept(chain -> {
            Object result = chain.proceed();
            try { attachLyrics((ViewGroup) chain.getThisObject(), profile); }
            catch (ReflectiveOperationException | RuntimeException error) { report("歌词页适配失败", error); }
            return result;
        });
        if (profile.tabs().loading() == null) return;
        Class<?> loading = Class.forName(LOADING, false, loader);
        hook(loading.getDeclaredMethod(profile.tabs().loading(), int.class)).intercept(chain -> {
            Object result = chain.proceed();
            runtime.loadingChanged((ViewGroup) chain.getThisObject());
            return result;
        });
    }
    private static boolean isLyricsTab(Object tab, View view, HostProfile profile) throws ReflectiveOperationException {
        Object model = field(tab, profile.tabs().data());
        String title = HostResources.text(view.getContext(), "lyrics_tab_title");
        return model != null && !title.isEmpty() && title.contentEquals(String.valueOf(field(model, profile.tabs().title())));
    }
    private void attachLyrics(ViewGroup tabs, HostProfile profile) throws ReflectiveOperationException {
        if (!HostResources.named(tabs, "bottom_sheet_tabbed_view")) return;
        HostProfile.Navigation nav = profile.tabs().navigation();
        Object pager = field(tabs, nav.pager());
        List<?> entries = (List<?>) invoke(pager, nav.entries(), new Class<?>[0]);
        Object tabBar = field(tabs, nav.bar());
        int tabCount = (Integer) invoke(tabBar, nav.count(), new Class<?>[0]);
        if (tabCount != entries.size()) return; // Native construction/clear notification, not a ready pager.
        boolean found = false;
        for (int physicalIndex = 0; physicalIndex < entries.size(); physicalIndex++) {
            Object entry = entries.get(physicalIndex);
            if (!isLyricsTab(field(entry, nav.entryModel()), tabs, profile)) continue;
            Object content = field(entry, nav.entryContent());
            if (!(content instanceof ViewGroup)) continue;
            found = true;
            // Entries already use physical order. Avoid a second RTL mapping.
            Object nativeTab = invoke(tabBar, nav.tab(), new Class<?>[]{int.class}, physicalIndex);
            View header = (View) field(nativeTab, nav.header());
            header.setEnabled(true); header.setAlpha(1f);
        }
        if (!found && !entries.isEmpty() && !missingTabLogged) {
            missingTabLogged = true;
            report("原生播放器未提供旧歌词 tab；使用 action-bar / engagement-panel 适配", null);
        }
    }
    private static Object field(Object object, String name) throws ReflectiveOperationException {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(object); }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(object.getClass().getName() + "." + name);
    }
    private static Object invoke(Object object, String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method method = object.getClass().getMethod(name, types); method.setAccessible(true); return method.invoke(object, args);
    }
    private void report(String message, Throwable error) {
        if (error == null) { Log.i("YtmLyrics", message); log(Log.INFO, "YtmLyrics", message); }
        else { Log.e("YtmLyrics", message, error); log(Log.ERROR, "YtmLyrics", message, error); }
    }
}
