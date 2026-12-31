package dev.ytmlyrics.hook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.media.session.MediaSession;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static dev.ytmlyrics.hook.HostProfile.*;

/** Second, independent check against the actual loader. Do not initialize host classes to probe them. */
final class HostChecks {
    private final ClassLoader loader;
    private final HostDiscovery.Progress progress;

    HostChecks(ClassLoader loader, HostDiscovery.Progress progress) {
        this.loader = loader;
        this.progress = progress;
    }

    HostProfile validate(HostProfile p) throws ReflectiveOperationException {
        p.checkShape(loader);
        require(type(p.holder()).isAssignableFrom(type(p.panel())));
        var view = type(p.panel()).getDeclaredMethod(p.access().content());
        require(!Modifier.isAbstract(view.getModifiers()));
        instance(type(HostDiscovery.name(DexIndex.LOADING)).getDeclaredMethod(p.access().loadingState(), int.class), void.class);
        Header header = check("header", p.header(), h -> p.checkHeader(loader));
        Tint tint = check("tint", p.tint(), t -> {
            Class<?> controller = type(p.controller());
            instance(controller.getDeclaredMethod(t.round(), GradientDrawable.class, int.class), void.class);
            instance(controller.getDeclaredMethod(t.style(), type(p.holder())), void.class);
            var update = type(t.layout()).getDeclaredMethod(t.update(), Context.class, boolean.class, boolean.class,
                    boolean.class, boolean.class, View.class, View.class, type(t.flags()), boolean.class);
            require(Modifier.isStatic(update.getModifiers()) && update.getReturnType() == void.class);
        });
        Tabs tabs = check("tabs", p.tabs(), t -> {
            Class<?> tab = type(t.model());
            var create = type(HostDiscovery.name(HostDiscovery.TABBED)).getDeclaredMethod(t.create(), tab, View.class, View.class);
            require(!Modifier.isStatic(create.getModifiers()) && !create.getReturnType().isPrimitive());
            require(fieldType(tab, t.data()) == Object.class);
            require(fieldType(type(t.titleOwner()), t.title()) == String.class);
            if (t.navigation() != null) navigation(create.getDeclaringClass(), create.getReturnType(), tab, t.navigation());
            if (t.loading() != null)
                instance(type(HostDiscovery.name(HostDiscovery.TAB_LOADING)).getDeclaredMethod(t.loading(), int.class), void.class);
        });
        String drawable = check("drawable", p.textDrawable(), d ->
                instance(type(d).getDeclaredMethod("draw", Canvas.class), void.class));
        Snackbar snack = check("snackbar", p.snackbar(), s -> {
            Class<?> sink = type(s.type()), notification = type(s.notification());
            instance(sink.getDeclaredMethod(s.show(), notification), void.class);
            require(sink.getDeclaredField(s.context()).getType() == Context.class);
            instance(notification.getMethod(s.text()), CharSequence.class);
        });
        Protocol protocol = check("custom_panel", p.protocol(), w -> protocol(p, w));
        ActionBar bar = protocol == null ? null : check("action_bar", p.actionBar(), a -> actionBar(a, protocol));
        HostPlaybackProfile playback = check("metadata", p.playback(), b -> metadata(b, p.endpoint()));
        if (playback != null) {
            var b = playback;
            String reader = check("type", b.reader(), ignored -> playbackType(b));
            var queue = check("queue", b.queue(), q -> queue(b, q));
            if (reader == null || queue == null) playback = b.withOptional(reader, queue);
        }
        return new HostProfile(p.label(), p.controller(), p.panel(), p.holder(), p.transition(), p.panelOpenFlags(),
                p.model(), p.endpoint(), p.register(), p.panelId(), p.ready(), p.access(), header, tint, tabs,
                drawable, snack, protocol, bar, playback);
    }

    private Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name, false, loader); }

    private static Class<?> fieldType(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        require(!Modifier.isStatic(field.getModifiers()));
        return field.getType();
    }

    private static Class<?> resultType(Class<?> owner, String method) throws ReflectiveOperationException {
        var getter = owner.getMethod(method);
        require(!Modifier.isStatic(getter.getModifiers()) && !getter.getReturnType().isPrimitive());
        return getter.getReturnType();
    }

    private void navigation(Class<?> tabs, Class<?> entry, Class<?> model, Navigation n) throws ReflectiveOperationException {
        instance(tabs.getDeclaredMethod(n.select(), int.class), void.class);
        Class<?> pager = tabs.getDeclaredField(n.pager()).getType();
        require(java.util.List.class.isAssignableFrom(pager.getMethod(n.entries()).getReturnType()));
        Class<?> bar = tabs.getDeclaredField(n.bar()).getType();
        instance(bar.getMethod(n.count()), int.class);
        Class<?> tab = bar.getMethod(n.tab(), int.class).getReturnType();
        require(View.class.isAssignableFrom(tab.getDeclaredField(n.header()).getType()));
        require(entry.getDeclaredField(n.entryModel()).getType() == model);
        require(entry.getDeclaredField(n.entryContent()).getType() == View.class);
    }

    private interface Test<T> { void run(T spec) throws ReflectiveOperationException; }
    private <T> T check(String feature, T spec, Test<T> test) {
        if (spec == null) return null;
        try { test.run(spec); return spec; }
        catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            progress.skipped(feature, "loader_mismatch");
            return null;
        }
    }

    private void protocol(HostProfile p, Protocol wire) throws ReflectiveOperationException {
        Class<?> base = type(wire.base()), extension = type(wire.extension());
        Class<?> builder = base.getMethod("createBuilder").getReturnType();
        require(builder.isAssignableFrom(type(wire.builder())));
        instance(builder.getMethod("copyOnWrite"), void.class);
        require(builder.getDeclaredField("instance").getType() == base);
        require(base.isAssignableFrom(builder.getMethod("build").getReturnType()));
        instance(type(wire.builder()).getMethod(wire.write(), extension, Object.class), void.class);
        message(wire.identifier(), base, int.class, String.class);
        message(wire.text(), base, String.class, null);
        message(wire.headerContent(), base, type(wire.text().type()), null);
        message(wire.header(), base, int.class, Object.class);
        message(wire.body(), base, int.class, Object.class);
        message(wire.show(), base, int.class, Object.class);
        constant(type(wire.show().type()), wire.showExtension(), extension);
        defaultInstance(wire.bodyContent(), wire.emptyBody(), base);
        defaultInstance(p.endpoint(), wire.defaultEndpoint(), base);
        Class<?> model = defaultInstance(p.model(), wire.defaultModel(), base);
        slot(model, wire.idCase(), int.class);
        slot(model, wire.idValue(), Object.class);
        slot(model, wire.headerField(), type(wire.header().type()));
        slot(model, wire.bodyField(), type(wire.body().type()));
        slot(model, wire.presence(), int.class);
        slot(model, wire.enabled(), boolean.class);
        slot(model, wire.fields().visualElementType(), int.class);
        slot(model, wire.fields().retainOnCleanup(), boolean.class);
        slot(model, wire.fields().updateRegisteredPanel(), boolean.class);
        require(Integer.bitCount(wire.fields().presenceBits()) == 6);
    }

    private static void slot(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
        Field field = owner.getField(name);
        require(!Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers()) && field.getType() == type);
    }

    private static void constant(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
        Field field = owner.getField(name);
        require(Modifier.isStatic(field.getModifiers()) && type.isAssignableFrom(field.getType()));
    }

    private Class<?> defaultInstance(String name, String field, Class<?> base) throws ReflectiveOperationException {
        Class<?> value = type(name);
        require(base.isAssignableFrom(value));
        constant(value, field, value);
        return value;
    }

    private void message(Message m, Class<?> base, Class<?> first, Class<?> second) throws ReflectiveOperationException {
        Class<?> owner = defaultInstance(m.type(), m.instance(), base);
        if (m.bits() != null) slot(owner, m.bits(), int.class);
        slot(owner, m.value(), first);
        if (second != null) slot(owner, m.other(), second);
    }

    private void actionBar(ActionBar bar, Protocol wire) throws ReflectiveOperationException {
        Class<?> presenter = type(bar.presenter()), renderer = type(bar.renderer());
        Class<?> bytes = type(bar.bytes()), extension = type(wire.extension());
        require(ViewGroup.class.isAssignableFrom(presenter.getDeclaredField(bar.container()).getType()));
        instance(presenter.getDeclaredMethod(bar.render(), renderer, boolean.class), void.class);
        if (bar.parser() != null) {
            var parser = presenter.getDeclaredMethod(bar.parser(), renderer);
            require(!Modifier.isStatic(parser.getModifiers()) && !parser.getReturnType().isPrimitive());
        }
        constant(type(bar.elements()), bar.elementsField(), extension);
        instance(renderer.getMethod(bar.read(), extension), Object.class);
        instance(bytes.getMethod(bar.unwrap()), byte[].class);
        var wrap = bytes.getMethod(bar.wrap(), byte[].class);
        require(Modifier.isStatic(wrap.getModifiers()) && wrap.getReturnType() == bytes);
        require(type(wire.base()).getMethod("toBuilder").getReturnType().isAssignableFrom(type(wire.builder())));
    }

    private void metadata(HostPlaybackProfile b, String endpoint) throws ReflectiveOperationException {
        Class<?> publisher = type(b.publisher()), contributor = type(b.contributor()), builder = type(b.metadataBuilder());
        require(endpoint.equals(b.endpoint()));
        instance(publisher.getDeclaredMethod(b.metadataBuilderMethod()), builder);
        instance(builder.getDeclaredMethod(b.metadataWriteMethod(), String.class, long.class), void.class);
        require(fieldType(publisher, b.contributorField()).isAssignableFrom(contributor));
        instance(fieldType(contributor, b.contributorProvider()).getMethod(b.providerMethod()), Object.class);
    }

    private void playbackType(HostPlaybackProfile b) throws ReflectiveOperationException {
        // The provider returns Object. During discovery the following check-cast identifies
        // the real manager, so the whole access path can be checked on a cache hit as well.
        Class<?> selected = resultType(type(b.manager()), b.current());
        Class<?> descriptor = resultType(selected, b.descriptor());
        require(fieldType(descriptor, b.descriptorEndpoint()) == type(b.endpoint()));
        HostPlaybackType.endpointReader(loader, b);
    }

    private void queue(HostPlaybackProfile profile, HostPlaybackProfile.Queue q) throws ReflectiveOperationException {
        Class<?> publisher = type(q.publisher()), item = type(q.item());
        instance(publisher.getDeclaredMethod(q.publish()), void.class);
        require(fieldType(publisher, q.context()) == Context.class);
        instance(item.getMethod(q.title()), String.class);
        instance(item.getMethod(q.artist()), String.class);
        for (String field : new String[]{q.managerProvider(), q.ownerProvider()})
            instance(fieldType(publisher, field).getMethod(profile.providerMethod()), Object.class);
        Class<?> session = fieldType(type(profile.publisher()), q.session());
        require(fieldType(session, q.compat()) == Object.class);
        require(fieldType(type(q.platformOwner()), q.platform()) == MediaSession.class);
        Class<?> manager = type(profile.manager()), idOwner = type(q.idOwner());
        instance(manager.getMethod(q.window()), java.util.List.class);
        if (q.alternate() != null) instance(manager.getMethod(q.alternate(), int.class), java.util.List.class);
        instance(idOwner.getMethod(q.queueId()), long.class);
        instance(idOwner.getMethod(q.videoId()), String.class);
    }
}
