package dev.ytmlyrics.hook;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import io.github.libxposed.api.XposedInterface.Hooker;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

/** Uses YTM's own engagement-panel controller, header, dismissal and content container. */
final class ModernPlayerAdapter {
    private final XposedModule api;
    private final LyricsRuntime runtime;
    private final LyricsRuntime.Logger logger;
    private final WeakHashMap<ViewGroup, Boolean> customPanels = new WeakHashMap<>();
    private volatile WeakReference<Object> controller = new WeakReference<>(null);
    private volatile WeakReference<View> waitingAction = new WeakReference<>(null);
    private volatile LyricsActionBinding<View> actionBinding;
    private HostPanelFactory factory;
    private Class<?> panelClass;
    private Method showPanel;
    private long pendingLyricsClick;
    private final HostProfile profile;
    private final DiagnosticJournal diagnostics;
    private boolean actionBoundLogged, playerBarLogged, reorderLogged, controllerLogged;

    ModernPlayerAdapter(XposedModule api, LyricsRuntime runtime, LyricsRuntime.Logger logger, HostProfile profile,
                        DiagnosticJournal diagnostics) {
        this.api = api; this.runtime = runtime; this.logger = logger; this.profile = profile;
        this.diagnostics = diagnostics;
    }
    private void diagnostic(DiagnosticJournal.Event event, String detail, Throwable error) {
        if (diagnostics != null) diagnostics.event(event, detail, error);
    }
    void install(ClassLoader loader) throws ReflectiveOperationException {
        factory = new HostPanelFactory(loader, profile);
        panelClass = factory.type(profile.model());
        showPanel = profile.panelOpenMethod(loader);
        showPanel.setAccessible(true);
        Class<?> controllerClass = factory.type(profile.controller());
        Class<?> panel = factory.type(profile.panel());
        api.hook(panel.getDeclaredMethod(profile.access().content())).intercept(chain -> {
            Object result = chain.proceed();
            try {
                String id = (String) HostPanelFactory.call(chain.getThisObject(), profile.panelId());
                if (!LyricsAction.panel(id) || !(result instanceof ViewGroup loading)) return result;
                pendingLyricsClick = 0;
                boolean custom = HostPanelFactory.ID.equals(id);
                diagnostic(custom ? FALLBACK_BODY : NATIVE_BODY, null, null);
                if (custom) customPanels.put(loading, true);
                // Only replace the content returned to the native presenter; keep its shell.
                View replacement = runtime.attach(loading);
                if (custom) HostPanelFactory.call(chain.getThisObject(), profile.ready());
                if (replacement != null) {
                    diagnostic(BODY_MOUNTED, "modern", null);
                    return replacement;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                diagnostic(BODY_FAILED, "modern", error);
                logger.write("歌词正文替换失败，保留原生正文", error);
            }
            return result;
        });
        if (profile.header() != null) optional("原生歌词标题", () -> installHeader(loader));
        if (profile.tint() != null) optional("标题背景联动", () -> installHeaderTint(controllerClass));
        optional("原生加载态", () -> installLoading(loader));
        if (profile.protocol() != null && optional("面板控制器", () -> installController(controllerClass))) {
            if (profile.snackbar() != null) optional("无歌词提示替换", this::installSnackbar);
            optional("歌词按钮激活", this::installButtons);
            if (profile.textDrawable() != null)
                optional("歌词按钮着色", () -> LyricsActionAppearance.install(api,loader,profile,this::isLyricsAction));
            if (profile.actionBar() != null) optional("歌词按钮顺序", this::installLyricsActionOrder);
        }
        logger.write(profile.label() + " modern player hooks installed", null);
    }

    boolean hasController() { return controller.get() != null; }

    /** Only inspect the existing player action bar, never walk or modify unrelated windows. */
    boolean pendingAction(View bar) {
        LyricsActionBinding<View> binding = actionBinding;
        if (binding == null || !bar.isShown()) return false;
        if (isLyricsAction(bar)) {
            if (!hasController()) {
                // An enabled native action will open its own panel and supply the controller.
                // Only a disabled action actually needs the fallback registration.
                if (!binding.needsController(bar)) return false;
                waitingAction = new WeakReference<>(bar);
                if (!hasController()) return true;
            }
            binding.bindExisting(bar);
            return false;
        }
        if (bar instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (pendingAction(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private void installController(Class<?> type) {
        // If discovery finished after initial registration, subsequent native panel opens
        // can still supply the controller without restarting the app.
        Hooker capture = chain -> {
            controller = new WeakReference<>(chain.getThisObject());
            var waiting = waitingAction;
            View button = waiting.get();
            if (button != null) {
                waiting.clear();
                try {
                    button.post(() -> {
                        try {
                            if (button.isAttachedToWindow() && hasController()) actionBinding.bindExisting(button);
                        } catch (RuntimeException | LinkageError error) { diagnostic(FEATURE_FAILED, "late_action", error); }
                    });
                } catch (RuntimeException error) { diagnostic(FEATURE_FAILED, "late_action", error); }
            }
            if (diagnostics != null && !controllerLogged) {
                controllerLogged = true;
                diagnostic(CONTROLLER_CAPTURED, null, null);
            }
            return chain.proceed();
        };
        for (Method method : type.getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) continue;
            if (method.equals(showPanel) || method.getName().equals(profile.access().find()) && method.getParameterCount() == 1
                    && method.getParameterTypes()[0] == String.class
                    || method.getReturnType() == void.class && method.getParameterCount() > 0
                    && method.getParameterTypes()[0] == panelClass) api.hook(method).intercept(capture);
        }
    }

    private interface Install { void run() throws ReflectiveOperationException; }
    private boolean optional(String feature, Install install) {
        try { install.run(); diagnostic(FEATURE_INSTALLED, feature, null); return true; }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            diagnostic(FEATURE_FAILED, feature, error);
            logger.write(feature + "不可用，保留其他歌词功能", error);
            return false;
        }
    }

    private void installHeader(ClassLoader loader) throws ReflectiveOperationException {
        profile.checkHeader(loader);
        HostProfile.Header spec = profile.header();
        Class<?> header=factory.type(spec.type());
        api.hook(header.getDeclaredMethod(spec.create(),Context.class)).intercept(chain->{
            try {
                Object previous=HostPanelFactory.get(chain.getThisObject(),spec.root());
                if(previous instanceof View view)runtime.unbindLyricsHeader(view);
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("无法恢复原生歌词标题",error);
            }
            Object result=chain.proceed();
            try {
                String id=(String)HostPanelFactory.get(chain.getThisObject(),spec.id());
                if(LyricsAction.panel(id) && result instanceof View view) {
                    Object title=HostPanelFactory.get(chain.getThisObject(),spec.title());
                    if(!runtime.bindLyricsHeader(view,title instanceof android.widget.TextView text?text:null,
                            title(view.getContext())))logger.write("原生标题槽未匹配，使用正文内快捷行",null);
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("原生歌词标题不可用，保留正文内快捷行",error);
            }
            return result;
        });
    }

    private void installHeaderTint(Class<?> controllerClass) throws ReflectiveOperationException {
        // The host may replace the rounded shell's background after the header is bound.
        api.hook(controllerClass.getDeclaredMethod(profile.round(),android.graphics.drawable.GradientDrawable.class,int.class))
                .intercept(chain->{Object result=chain.proceed();runtime.tintHeaders();return result;});
        api.hook(controllerClass.getDeclaredMethod(profile.style(),factory.type(profile.holder())))
                .intercept(chain->{Object result=chain.proceed();runtime.tintHeaders();return result;});
        HostProfile.Tint tint = profile.tint();
        api.hook(factory.type(tint.layout()).getDeclaredMethod(tint.update(),Context.class,boolean.class,boolean.class,boolean.class,
                boolean.class,View.class,View.class,factory.type(tint.flags()),boolean.class)).intercept(chain->{
            boolean first=chain.getArg(5) instanceof View view && runtime.restoreHeaderBackground(view);
            boolean second=chain.getArg(6) instanceof View view && runtime.restoreHeaderBackground(view);
            try { return chain.proceed(); }
            finally { if(first || second)runtime.tintHeaders(); }
        });
    }

    private void installButtons() throws ReflectiveOperationException {
        Class<?> action=factory.type("com.facebook.litho.ComponentHost");
        // Server-rendered Chinese labels can coexist with English local resources. Track the
        // actual lyric action instead of assuming its feedback uses the local resource language.
        api.hook(View.class.getDeclaredMethod("performClick")).intercept(chain -> {
            View clicked = (View) chain.getThisObject();
            boolean lyricsAction = isLyricsAction(clicked);
            pendingLyricsClick = lyricsAction ? android.os.SystemClock.uptimeMillis() : 0;
            if (lyricsAction) diagnostic(ACTION_CLICKED, null, null);
            Object result=chain.proceed();
            if(lyricsAction && Boolean.FALSE.equals(result)) {
                diagnostic(ACTION_UNHANDLED, null, null);
                try {if(openCustom(clicked.getContext()))return true;}
                catch(ReflectiveOperationException|RuntimeException|LinkageError error){
                    diagnostic(FALLBACK_FAILED,"click",error);
                    logger.write("歌词按钮打开失败",error);
                }
            }
            return result;
        });
        // Litho may apply the disabled properties before it binds the accessibility label.
        // Repair once at label binding, then keep only this action enabled across rebinds.
        var binding=new LyricsActionBinding<>(new LyricsActionBinding.Port<View>() {
            @Override public boolean matches(View view){return isLyricsAction(view);}
            @Override public boolean enabled(View view){return view.isEnabled();}
            @Override public boolean clickable(View view){return view.isClickable();}
            @Override public float alpha(View view){return view.getAlpha();}
            @Override public void apply(View view,boolean enabled,boolean clickable,float alpha){view.setEnabled(enabled);view.setClickable(clickable);view.setAlpha(alpha);}
        });
        api.hook(action.getMethod("setContentDescription",CharSequence.class)).intercept(chain->{
            View view=(View)chain.getThisObject();binding.beforeLabel(view);
            Object result=chain.proceed();binding.afterLabel(view);
            if (diagnostics != null && !actionBoundLogged && isLyricsAction(view)) {
                actionBoundLogged = true;
                diagnostic(ACTION_BOUND, null, null);
            }
            return result;
        });
        for(String name:new String[]{"setEnabled","setClickable","setAlpha"}) {
            boolean alpha=name.equals("setAlpha");
            api.hook(action.getMethod(name,alpha?float.class:boolean.class)).intercept(chain->{
                Object original=chain.getArg(0);
                Object value=binding.requested((View)chain.getThisObject(),name,original);
                return value.equals(original) ? chain.proceed():chain.proceed(new Object[]{value});
            });
        }
        actionBinding = binding;
    }

    private void installLoading(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> loading = Class.forName(HostDiscovery.name(DexIndex.LOADING), false, loader);
        Method contentState = loading.getDeclaredMethod(profile.access().loadingState(), int.class);
        contentState.setAccessible(true);
        api.hook(contentState).intercept(chain -> {
            Object result = chain.proceed();
            ViewGroup root = (ViewGroup) chain.getThisObject();
            try {
                if (customPanels.containsKey(root) && (Integer) chain.getArg(0) != 2) contentState.invoke(root, 2);
                runtime.loadingChanged(root);
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("歌词加载态处理失败，保留原生加载态",error);
            }
            return result;
        });
    }

    private void installSnackbar() throws ReflectiveOperationException {
        // Exact native snackbar sink for the no-lyrics action; other notifications and native
        // lyric endpoints are unchanged. Only a successful native-panel open replaces the feedback.
        HostProfile.Snackbar snack = profile.snackbar();
        api.hook(factory.type(snack.type()).getDeclaredMethod(snack.show(), factory.type(snack.notification()))).intercept(chain -> {
            try {
                Context current = (Context) HostPanelFactory.get(chain.getThisObject(), snack.context());
                CharSequence text = (CharSequence) HostPanelFactory.call(chain.getArg(0), snack.text());
                if (text != null && current.getPackageName().equals("com.google.android.apps.youtube.music")) {
                    String expected = HostResources.text(current, "lyrics_not_available_at_this_time");
                    boolean fromLyricsAction = pendingLyricsClick > 0 && android.os.SystemClock.uptimeMillis() - pendingLyricsClick < 1500;
                    if ((!expected.isEmpty() && expected.contentEquals(text)) || fromLyricsAction) {
                        diagnostic(NO_LYRICS_FEEDBACK, null, null);
                        pendingLyricsClick = 0;
                        if (openCustom(current)) return null;
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                diagnostic(FALLBACK_FAILED, "feedback", error);
                logger.write("无法打开原生自定义歌词面板，保留原生提示", error);
            }
            return chain.proceed();
        });
    }

    private void installLyricsActionOrder() throws ReflectiveOperationException {
        // The presenter renders both client-generated and server-provided player action bars.
        // Only replace the Elements bytes of this bar; do not reorder mounted RecyclerView children.
        HostProfile.ActionBar action = profile.actionBar();
        HostProfile.Protocol wire = profile.protocol();
        Class<?> presenter = factory.type(action.presenter());
        Class<?> renderer = factory.type(action.renderer());
        Class<?> extension = factory.type(wire.extension());
        Class<?> byteString = factory.type(action.bytes());
        Field bar = presenter.getDeclaredField(action.container());
        bar.setAccessible(true);
        Object elements = factory.type(action.elements()).getField(action.elementsField()).get(null);
        Method read = renderer.getMethod(action.read(), extension);
        Method bytes = byteString.getMethod(action.unwrap());
        Method wrap = byteString.getMethod(action.wrap(), byte[].class);
        Method toBuilder = factory.type(wire.base()).getMethod("toBuilder");
        Method write = factory.type(wire.builder()).getMethod(wire.write(), extension, Object.class);
        Method render = presenter.getDeclaredMethod(action.render(), renderer, boolean.class);
        Method parse = action.parser() == null ? null : presenter.getDeclaredMethod(action.parser(), renderer);
        Hooker reorder = chain -> {
            Object original = chain.getArg(0);
            Object replacement = original;
            try {
                if (bar.get(chain.getThisObject()) instanceof View view && HostResources.named(view, "video_action_bar")) {
                    if (diagnostics != null && !playerBarLogged) {
                        playerBarLogged = true;
                        diagnostic(PLAYER_BAR, null, null);
                    }
                    byte[] before = (byte[]) bytes.invoke(read.invoke(original, elements));
                    byte[] after = LyricsActionOrder.moveFallback(before, title(view.getContext()));
                    if (before != after) {
                        Object builder = toBuilder.invoke(original);
                        write.invoke(builder, elements, wrap.invoke(null, after));
                        replacement = HostPanelFactory.call(builder, "build");
                        if (diagnostics != null && !reorderLogged) {
                            reorderLogged = true;
                            diagnostic(ACTION_REORDERED, null, null);
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("歌词按钮重排失败，保留播放器原始排列", error);
            }
            if (replacement == original) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[0] = replacement;
            return chain.proceed(args);
        };
        api.hook(render).intercept(reorder);
        // The alternate action bar parses the renderer before handing it to layout.
        if (parse != null) api.hook(parse).intercept(reorder);
    }
    private boolean openCustom(Context current) throws ReflectiveOperationException {
        Object host = controller.get();
        if (host == null || profile.protocol() == null) { diagnostic(FALLBACK_NO_CONTROLLER,null,null); return false; }
        Method find = host.getClass().getMethod(profile.access().find(), String.class); find.setAccessible(true);
        if (find.invoke(host, HostPanelFactory.ID) == null) {
            diagnostic(FALLBACK_REGISTER, null, null);
            Method register = host.getClass().getMethod(profile.register(), panelClass); register.setAccessible(true);
            register.invoke(host, factory.model(title(current)));
        }
        if (find.invoke(host, HostPanelFactory.ID) == null) {
            diagnostic(FALLBACK_NOT_REGISTERED, null, null);
            logger.write("原生歌词面板未注册，保留原生提示", null); return false;
        }
        Object endpoint = factory.endpoint();
        // The earlier two-argument entry point delegated with both options disabled.
        Object shown = profile.panelOpenFlags()
                ? showPanel.invoke(host, endpoint, null, false, false)
                : showPanel.invoke(host, endpoint, null);
        if (shown == null) {
            diagnostic(FALLBACK_NOT_SHOWN, null, null);
            logger.write("原生控制器未打开歌词面板，保留原生提示", null); return false;
        }
        diagnostic(FALLBACK_SHOWN, null, null);
        logger.write("custom lyrics opened in native engagement panel", null);
        return true;
    }
    private static String title(Context context) {
        String value = HostResources.text(context, "lyrics_tab_title");
        return value.isEmpty() ? "Lyrics" : value;
    }
    private boolean isLyricsAction(View view) {
        if(!view.getClass().getName().equals("com.facebook.litho.ComponentHost"))return false;
        String label=view.getContentDescription()==null?"":view.getContentDescription().toString();
        return LyricsAction.matches(view.getClass().getName(),label,title(view.getContext()));
    }
}
