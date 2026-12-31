package dev.ytmlyrics.hook;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** The same adapter contract is used for built-in and locally discovered hosts. */
record HostProfile(String label, String controller, String panel, String holder, String transition,
                   boolean panelOpenFlags, String model, String endpoint, String register,
                   String panelId, String ready, Access access, Header header, Tint tint,
                   Tabs tabs, String textDrawable, Snackbar snackbar, Protocol protocol,
                   ActionBar actionBar, HostPlaybackProfile playback) {
    record Access(String find, String open, String content, String container, String loadingState) {}
    record Header(String type, String create, String root, String title, String id) {}
    record Tint(String round, String style, String layout, String update, String flags) {}
    record Tabs(String model, String create, String data, String title, String titleOwner,
                String loading, Navigation navigation) {}
    record Navigation(String select, String pager, String entries, String bar, String count,
                      String tab, String entryModel, String entryContent, String header) {}
    record Snackbar(String type, String show, String context, String notification, String text) {}
    record ActionBar(String presenter, String container, String render, String parser, String renderer,
                     String elements, String elementsField, String bytes, String unwrap, String wrap, String read) {}
    record PanelFields(String visualElementType, String retainOnCleanup, String updateRegisteredPanel, int presenceBits) {}
    record Message(String type, String instance, String bits, int mask, String value, String other) {}
    record Protocol(String base, String builder, String extension, String write,
                    Message identifier, Message text, Message headerContent, Message header,
                    Message body, String bodyContent, String emptyBody, Message show, String showExtension,
                    String defaultEndpoint, String defaultModel, String presence, String idCase, String idValue,
                    String headerField, String bodyField, String enabled, PanelFields fields) {}

    String round() { return tint.round(); }
    String style() { return tint.style(); }
    PanelFields panelFields() { return protocol.fields(); }

    private static final PanelFields ORIGINAL_PANEL_FIELDS =
            new PanelFields("D", "A", "B", (1 << 1) | (1 << 2) | (1 << 7) | (1 << 24) | (1 << 21) | (1 << 22));
    private static final PanelFields PANEL_FIELDS_949 =
            new PanelFields("E", "B", "C", (1 << 1) | (1 << 2) | (1 << 7) | (1 << 25) | (1 << 22) | (1 << 23));

    static final HostProfile V941 = builtIn("9.41.52", "vlf", "vke", "vly", "vko", "vmc", "vui", "vkm", false,
            "afop", "a", "fsd", "w", "w", "W", "C", "F", "jgp", "aeav", "jma", "a", null, "akmt", "armg",
            "aicy", "aics", "aich", "aibu", "akpp", "ajrz", "akpj", "akwe", "akpu", "akpo", "akpn", "apjo", "apsq",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V941);
    static final HostProfile V945 = builtIn("9.45.51", "voy", "vnx", "vpr", "voh", "vpv", "vyi", "vof", false,
            "afzz", "b", "fqk", "x", "x", "Y", "D", "G", "jgk", "aelx", "jlw", "a", null, "akya", "aryu",
            "ainz", "aint", "aini", "aimv", "alax", "akda", "alar", "alhl", "albc", "alaw", "alav", "apvy", "aqfd",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V945);
    static final HostProfile V947 = builtIn("9.47.53", "vlx", "vkx", "vmq", "vlh", "vmu", "vvu", "vlf", false,
            "xhm", "b", "fpz", "x", "x", "Y", "D", "G", "jhj", "aemb", "jnf", "a", null, "akyy", "asau",
            "aior", "aiol", "aioa", "ainn", "albw", "akdw", "albq", "alil", "alcb", "albv", "albu", "apxo", "aqgv",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V947);
    static final HostProfile V949 = builtIn("9.49.51", "vpu", "vot", "vqp", "vpd", "vqt", "vzr", "vpb", true,
            "xsq", "a", "fqv", "w", "x", "Y", "E", "H", "jjc", "aerq", "jpb", "g", "e", "alfp", "ashn",
            "aiuy", "aius", "aiuh", "aitu", "alin", "akkk", "alih", "alpc", "alis", "alim", "alil", "aqei", "aqnp",
            PANEL_FIELDS_949, HostPlaybackProfile.V949);
    static final HostProfile V950 = builtIn("9.50.51", "vqv", "vpr", "vrn", "vqb", "vrr", "wak", "vpz", true,
            "xtk", "a", "fqe", "w", "x", "Y", "F", "I", "jji", "aeuc", "jpm", "g", "e", "alih", "asku",
            "aixq", "aixk", "aiwz", "aiwm", "allf", "aknd", "alkz", "alru", "allk", "alle", "alld", "aqhl", "aqqt",
            PANEL_FIELDS_949, HostPlaybackProfile.V950);

    private static HostProfile builtIn(String label, String controller, String panel, String header, String holder,
                   String layout, String flags, String transition, boolean panelOpenFlags,
                   String tabModel, String tabData, String textDrawable,
                   String register, String panelId, String ready, String round, String style,
                   String snackbar, String notification, String presenter, String presenterContainer,
                   String presenterParser, String renderer, String elements,
                   String proto, String builder, String extension, String bytes,
                   String model, String endpoint, String identifier, String text, String headerContent,
                   String headerModel, String body, String bodyContent, String show,
                   PanelFields panelFields, HostPlaybackProfile playback) {
        var wire = new Protocol(proto, builder, extension, "e",
                new Message(identifier, "a", "b", 3, "c", "d"),
                new Message(text, "a", "b", 1, "d", null),
                new Message(headerContent, "a", "b", 2, "e", null),
                new Message(headerModel, "a", null, 0, "b", "c"),
                new Message(body, "a", null, 0, "b", "c"), bodyContent, "a",
                new Message(show, "a", null, 0, "d", "e"), "b",
                "a", "b", "c", "e", "f", "g", "h", "m", panelFields);
        return new HostProfile(label, controller, panel, holder, transition, panelOpenFlags, model, endpoint,
                register, panelId, ready, new Access("c", "e", "c", "h", "g"),
                new Header(header, "c", "F", "J", "O"), new Tint(round, style, layout, "g", flags),
                new Tabs(tabModel, "C", tabData, "e", null, "h", new Navigation("r", "a", "c", "b", "b", "c", "d", "c", "g")),
                textDrawable,
                new Snackbar(snackbar, "d", "a", notification, "e"), wire,
                new ActionBar(presenter, presenterContainer, "b", presenterParser, renderer, elements,
                        "a", bytes, "G", "J", "b"), playback);
    }

    private record BuiltIn(HostProfile profile, long versionCode) {}
    private static final BuiltIn[] BUILT_INS = {
            new BuiltIn(V950, 95051240), new BuiltIn(V949, 94951240), new BuiltIn(V947, 94753240),
            new BuiltIn(V945, 94551240), new BuiltIn(V941, 94152240)
    };

    static HostProfile detect(ClassLoader loader, DiagnosticJournal diagnostics) {
        return detect(loader, diagnostics, null, -1);
    }

    /** An unknown release must not inherit a partial old mapping just because a few names match. */
    static HostProfile detect(ClassLoader loader, DiagnosticJournal diagnostics, String version, long versionCode) {
        for (BuiltIn preset : BUILT_INS) {
            HostProfile profile = preset.profile();
            if (version != null && (!version.equals(profile.label) || versionCode != preset.versionCode())) continue;
            try {
                profile.checkShape(loader);
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_SELECTED, profile.label, null);
                return profile;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_REJECTED, profile.label, error);
            }
        }
        return null;
    }

    Class<?> type(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    Method panelOpenMethod(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> control = type(loader, controller);
        Class<?> endpointType = type(loader, endpoint);
        Class<?> transitionType = type(loader, transition);
        return panelOpenFlags
                ? control.getMethod(access.open, endpointType, transitionType, boolean.class, boolean.class)
                : control.getMethod(access.open, endpointType, transitionType);
    }

    void checkShape(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> control = type(loader, controller), page = type(loader, panel);
        Class<?> modelType = type(loader, model), holderType = type(loader, holder);
        instance(control.getMethod(register, modelType), void.class);
        instance(control.getMethod(access.find, String.class), holderType);
        instance(panelOpenMethod(loader), holderType);
        instance(page.getDeclaredMethod(access.content), View.class);
        instance(page.getMethod(panelId), String.class);
        instance(page.getDeclaredMethod(ready), void.class);
        var container = page.getField(access.container);
        require(!Modifier.isStatic(container.getModifiers()) && ViewGroup.class.isAssignableFrom(container.getType()));
    }

    void checkHeader(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> title = type(loader, header.type);
        instance(title.getDeclaredMethod(header.create, Context.class), View.class);
        require(title.getDeclaredField(header.root).getType() == LinearLayout.class);
        require(title.getDeclaredField(header.title).getType() == TextView.class);
        require(title.getDeclaredField(header.id).getType() == String.class);
    }

    static void instance(Method method, Class<?> returns) throws NoSuchMethodException {
        require(!Modifier.isStatic(method.getModifiers()) && method.getReturnType() == returns);
    }

    static void require(boolean condition) throws NoSuchMethodException {
        if (!condition) throw new NoSuchMethodException("Host method or field type changed");
    }
}
