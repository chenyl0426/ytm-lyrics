package dev.ytmlyrics.hook;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Builds the same native panel schema used by YTM, with an independently registered ID. */
final class HostPanelFactory {
    static final String ID = "dev.ytmlyrics.lyrics-panel";
    private final ClassLoader loader;
    private final HostProfile profile;
    HostPanelFactory(ClassLoader loader, HostProfile profile) { this.loader = loader; this.profile = profile; }

    Object model(String title) throws ReflectiveOperationException {
        HostProfile.Protocol wire = profile.protocol();
        Object text = message(wire.text(), title, null);
        Object headerContent = message(wire.headerContent(), text, null);
        Object header = message(wire.header(), PanelDiscovery.TITLE_HEADER, headerContent);
        Object empty = type(wire.bodyContent()).getField(wire.emptyBody()).get(null);
        Object body = message(wire.body(), PanelDiscovery.EMPTY_BODY, empty);
        HostProfile.PanelFields fields = profile.panelFields();
        return new Proto(profile.model(), wire.defaultModel()).set(wire.idCase(), 18)
                .set(wire.idValue(), identifier()).set(wire.headerField(), header).set(wire.bodyField(), body)
                .set(wire.enabled(), true).set(fields.visualElementType(), 95102)
                .set(fields.retainOnCleanup(), true).set(fields.updateRegisteredPanel(), true)
                .set(wire.presence(), fields.presenceBits()).build();
    }
    private Object identifier() throws ReflectiveOperationException {
        // WATCH has wire value 1 in the native panel identifier.
        return message(profile.protocol().identifier(), 1, ID);
    }
    private Object message(HostProfile.Message spec, Object first, Object second) throws ReflectiveOperationException {
        Proto proto = new Proto(spec.type(), spec.instance());
        if (spec.bits() != null) proto.set(spec.bits(), spec.mask());
        proto.set(spec.value(), first);
        if (spec.other() != null) proto.set(spec.other(), second);
        return proto.build();
    }
    Object endpoint() throws ReflectiveOperationException {
        HostProfile.Protocol wire = profile.protocol();
        Object show = message(wire.show(), 10, identifier());
        Proto endpoint = new Proto(profile.endpoint(), wire.defaultEndpoint());
        Object extension = type(wire.show().type()).getField(wire.showExtension()).get(null);
        Method setExtension = endpoint.builder.getClass().getMethod(wire.write(), type(wire.extension()), Object.class);
        setExtension.setAccessible(true);
        setExtension.invoke(endpoint.builder, extension, show);
        return endpoint.build();
    }
    Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name, false, loader); }
    static Object get(Object value, String name) throws ReflectiveOperationException {
        for (Class<?> cls = value.getClass(); cls != null; cls = cls.getSuperclass()) {
            try { Field field = cls.getDeclaredField(name); field.setAccessible(true); return field.get(value); }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(value.getClass().getName() + "." + name);
    }
    private final class Proto {
        final Object builder;
        Proto(String name, String defaultField) throws ReflectiveOperationException {
            Object defaultInstance = type(name).getField(defaultField).get(null);
            builder = call(defaultInstance, "createBuilder");
        }
        Proto set(String name, Object value) throws ReflectiveOperationException {
            call(builder, "copyOnWrite");
            Object instance = get(builder, "instance");
            Field field = instance.getClass().getField(name);
            field.setAccessible(true); field.set(instance, value);
            return this;
        }
        Object build() throws ReflectiveOperationException { return call(builder, "build"); }
    }
    static Object call(Object object, String name) throws ReflectiveOperationException {
        Method method = object.getClass().getMethod(name); method.setAccessible(true); return method.invoke(object);
    }
}
