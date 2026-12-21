package dev.ytmlyrics.hook;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;

/** Known native UI shapes; a version number alone cannot validate an obfuscated binding. */
record HostProfile(String label, String controller, String panel, String header, String holder,
                   String layout, String flags, String transition, boolean panelOpenFlags,
                   String tabModel, String tabData, String textDrawable,
                   String register, String panelId, String ready, String round, String style,
                   String snackbar, String notification, String presenter, String presenterContainer,
                   String presenterParser, String renderer, String elements,
                   String proto, String builder, String extension, String bytes,
                   String model, String endpoint, String identifier, String text, String headerContent,
                   String headerModel, String body, String bodyContent, String show,
                   PanelFields panelFields, HostPlaybackProfile playback) {
    record PanelFields(String visualElementType, String retainOnCleanup, String updateRegisteredPanel, int presenceBits) {}

    private static final PanelFields ORIGINAL_PANEL_FIELDS =
            new PanelFields("D", "A", "B", (1 << 24) | (1 << 21) | (1 << 22));
    private static final PanelFields PANEL_FIELDS_949 =
            new PanelFields("E", "B", "C", (1 << 25) | (1 << 22) | (1 << 23));

    static final HostProfile V941 = new HostProfile("9.41.52", "vlf", "vke", "vly", "vko", "vmc", "vui", "vkm", false,
            "afop", "a", "fsd", "w", "w", "W", "C", "F", "jgp", "aeav", "jma", "a", null, "akmt", "armg",
            "aicy", "aics", "aich", "aibu", "akpp", "ajrz", "akpj", "akwe", "akpu", "akpo", "akpn", "apjo", "apsq",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V941);
    static final HostProfile V945 = new HostProfile("9.45.51", "voy", "vnx", "vpr", "voh", "vpv", "vyi", "vof", false,
            "afzz", "b", "fqk", "x", "x", "Y", "D", "G", "jgk", "aelx", "jlw", "a", null, "akya", "aryu",
            "ainz", "aint", "aini", "aimv", "alax", "akda", "alar", "alhl", "albc", "alaw", "alav", "apvy", "aqfd",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V945);
    static final HostProfile V947 = new HostProfile("9.47.53", "vlx", "vkx", "vmq", "vlh", "vmu", "vvu", "vlf", false,
            "xhm", "b", "fpz", "x", "x", "Y", "D", "G", "jhj", "aemb", "jnf", "a", null, "akyy", "asau",
            "aior", "aiol", "aioa", "ainn", "albw", "akdw", "albq", "alil", "alcb", "albv", "albu", "apxo", "aqgv",
            ORIGINAL_PANEL_FIELDS, HostPlaybackProfile.V947);
    static final HostProfile V949 = new HostProfile("9.49.51", "vpu", "vot", "vqp", "vpd", "vqt", "vzr", "vpb", true,
            "xsq", "a", "fqv", "w", "x", "Y", "E", "H", "jjc", "aerq", "jpb", "g", "e", "alfp", "ashn",
            "aiuy", "aius", "aiuh", "aitu", "alin", "akkk", "alih", "alpc", "alis", "alim", "alil", "aqei", "aqnp",
            PANEL_FIELDS_949, HostPlaybackProfile.V949);
    static final HostProfile V950 = new HostProfile("9.50.51", "vqv", "vpr", "vrn", "vqb", "vrr", "wak", "vpz", true,
            "xtk", "a", "fqe", "w", "x", "Y", "F", "I", "jji", "aeuc", "jpm", "g", "e", "alih", "asku",
            "aixq", "aixk", "aiwz", "aiwm", "allf", "aknd", "alkz", "alru", "allk", "alle", "alld", "aqhl", "aqqt",
            PANEL_FIELDS_949, HostPlaybackProfile.V950);

    static HostProfile detect(ClassLoader loader, DiagnosticJournal diagnostics) {
        for (HostProfile profile : new HostProfile[]{V950, V949, V947, V945, V941}) {
            try {
                profile.checkShape(loader);
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_SELECTED, profile.label, null);
                return profile;
            } catch (ReflectiveOperationException | LinkageError error) {
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_REJECTED, profile.label, error);
                // Unknown shapes are never hooked by choosing the closest version number.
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
                ? control.getMethod("e", endpointType, transitionType, boolean.class, boolean.class)
                : control.getMethod("e", endpointType, transitionType);
    }

    private void checkShape(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> control = type(loader, controller), page = type(loader, panel);
        Class<?> modelType = type(loader, model), holderType = type(loader, holder);
        require(control.getMethod(register, modelType).getReturnType() == void.class);
        require(control.getMethod("c", String.class).getReturnType() == holderType);
        require(panelOpenMethod(loader).getReturnType() == holderType);
        require(page.getDeclaredMethod("c").getReturnType() == View.class);
        require(page.getMethod(panelId).getReturnType() == String.class);
        require(page.getDeclaredMethod(ready).getReturnType() == void.class);
        require(ViewGroup.class.isAssignableFrom(page.getField("h").getType()));
    }

    void checkHeader(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> title = type(loader, header);
        require(title.getDeclaredMethod("c", Context.class).getReturnType() == View.class);
        require(title.getDeclaredField("F").getType() == LinearLayout.class);
        require(title.getDeclaredField("J").getType() == TextView.class);
        require(title.getDeclaredField("O").getType() == String.class);
    }

    private static void require(boolean condition) throws NoSuchMethodException {
        if (!condition) throw new NoSuchMethodException("Host method or field type changed");
    }
}
