package dev.ytmlyrics.hook;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static dev.ytmlyrics.hook.DexIndex.*;
import static dev.ytmlyrics.hook.DexIndex.Anchor.*;
import static dev.ytmlyrics.hook.DexReader.*;
import static dev.ytmlyrics.hook.HostProfile.*;

/** Matches relationships in the installed app. This path never consults a version or a built-in profile. */
final class HostDiscovery {
    static final String TABBED = "Lcom/google/android/apps/youtube/music/ui/tabs/TabbedView;";
    static final String TAB_LAYOUT = "Lcom/google/android/material/tabs/TabLayout;";
    static final String TAB_LOADING = "Lcom/google/android/apps/youtube/music/ui/components/loading/LoadingFrameLayout;";
    static final String CHAR_SEQUENCE = "Ljava/lang/CharSequence;";
    enum Stage { ENTRY, PANEL, ACTIONS, PLAYBACK, VERIFY }
    interface Progress {
        void stage(Stage stage, int done, int total);
        default void skipped(String feature, String reason) {}
    }

    static final class Mismatch extends RuntimeException {
        Mismatch(String reason) { super(reason); }
    }

    static void expect(boolean condition, String reason) {
        if (!condition) throw new Mismatch(reason);
    }

    static <T> T only(Iterable<T> values, Predicate<T> match, String reason) {
        T result = null;
        for (T value : values) {
            if (!match.test(value)) continue;
            if (result != null) throw new Mismatch(reason + "_ambiguous");
            result = value;
        }
        if (result == null) throw new Mismatch(reason + "_missing");
        return result;
    }

    static String name(String descriptor) {
        expect(descriptor != null && descriptor.startsWith("L") && descriptor.endsWith(";"), "type");
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private final DexIndex dex;
    private final Progress progress;

    private HostDiscovery(DexIndex dex, Progress progress) {
        this.dex = dex;
        this.progress = progress;
    }

    static HostProfile scan(List<File> installed, Progress progress) throws IOException {
        progress.stage(Stage.ENTRY, 0, 0);
        var index = new DexIndex(installed, (done, total) -> progress.stage(Stage.ENTRY, done, total));
        return new HostDiscovery(index, progress).resolve();
    }

    private <T> T optional(String label, Supplier<T> query) {
        try { return query.get(); }
        catch (Mismatch e) { progress.skipped(label, e.getMessage()); return null; }
    }

    private HostProfile resolve() {
        progress.stage(Stage.PANEL, 0, 0);
        Panel panel = findPanel();
        String page = panel.page, controller = panel.controller, holder = panel.holder;
        String endpoint = panel.full.args().get(0), model = panel.register.args().get(0);
        Header header = optional("header", () -> header(page));
        Tint tint = optional("tint", () -> tint(controller, holder));
        Protocol protocol = optional("custom_panel", () ->
                new PanelDiscovery(dex).resolve(model, endpoint, panel.full, panel.register));

        progress.stage(Stage.ACTIONS, 0, 0);
        Tabs tabs = optional("tabs", this::tabs);
        Snackbar snackbar = optional("snackbar", this::snackbar);
        String drawable = optional("drawable", () -> name(only(dex.roots(DRAWABLE), c -> dex.methods(c).stream()
                .anyMatch(m -> m.is("V", "Landroid/graphics/Canvas;") && m.name().equals("draw")), "drawable")));
        ActionBar bar = protocol == null ? null : optional("action_bar", () -> actionBar(protocol));

        progress.stage(Stage.PLAYBACK, 0, 0);
        HostPlaybackProfile playback = optional("playback", () -> new PlaybackDiscovery(dex, progress).resolve(endpoint));
        return new HostProfile("auto", name(controller), name(page), name(holder), name(panel.full.args().get(1)),
                panel.open.args().size() == 4, name(model), name(endpoint), panel.register.name(),
                panel.id.name(), panel.ready.name(), panel.access, header, tint, tabs,
                drawable, snackbar, protocol, bar, playback);
    }

    private record Panel(String page, String controller, String holder, Method register, Method full,
                         Method open, Method id, Method ready, Access access) {}

    /** Compare complete, connected contracts. An unrelated view with similar fields is not a match. */
    private Panel findPanel() {
        List<Panel> matches = new ArrayList<>();
        Mismatch rejected = null;
        for (String page : dex.roots(PANEL)) {
            if (dex.methods(page).stream().noneMatch(m -> m.is(VIEW) && !m.isStatic())) continue;
            for (String controller : dex.roots(CONTROLLER)) {
                List<Method> candidates = dex.methods(controller).stream().filter(m -> m.isPublic() && !m.isStatic()
                        && m.args().equals(List.of(STRING)) && !m.result().equals(OBJECT)
                        && dex.inherits(page, m.result())).toList();
                for (Method find : candidates) {
                    try { matches.add(panel(page, controller, find)); }
                    catch (Mismatch e) { rejected = e; }
                }
            }
        }
        if (matches.isEmpty() && rejected != null) throw rejected;
        return only(matches, ignored -> true, "panel");
    }

    private Panel panel(String page, String controller, Method find) {
        Field loading = only(dex.fields(page), f -> f.type().equals(LOADING) && !f.isStatic(), "loading");
        Field container = only(dex.fields(page), f -> f.type().equals(STICKY) && (f.flags() & 9) == 1, "container");
        expect(dex.inherits(STICKY, "Landroid/widget/FrameLayout;")
                && dex.inherits(LOADING, "Landroid/widget/FrameLayout;"), "panel_views");
        Method content = only(dex.methods(page), m -> m.is(VIEW) && !m.isStatic()
                && dex.code(m).reads(page, loading.name()), "content");
        Method ready = only(dex.methods(page), m -> {
            if (!m.is("V") || !m.isPublic() || m.isStatic() || m.name().startsWith("<")) return false;
            Code code = dex.code(m);
            return code.reads(page, loading.name()) && code.integers.contains(2)
                    && code.calls.stream().anyMatch(call -> call.owner().equals(LOADING) && call.is("V", "I"));
        }, "ready");
        Method state = only(dex.code(ready).calls, m -> m.owner().equals(LOADING) && m.is("V", "I"), "loading_state");
        List<Method> methods = dex.methods(controller);
        String holder = find.result();
        Method id = only(dex.methods(holder), m -> m.is(STRING) && !m.isStatic(), "panel_id");
        expect(dex.methods(holder).stream().anyMatch(m -> m.name().equals(content.name()) && m.is(VIEW)), "body_contract");

        // The two-argument API and its four-argument delegate coexist on older players.
        Method full = only(methods, m -> {
            if (!m.isPublic() || m.isStatic() || !m.result().equals(holder)
                    || !(m.args().size() == 2 || m.args().size() == 4 && m.args().subList(2, 4).equals(List.of("Z", "Z")))
                    || !m.args().get(0).startsWith("L") || !m.args().get(1).startsWith("L")) return false;
            Code code = dex.code(m);
            if (code.calls.stream().noneMatch(call -> call.owner().equals(holder)
                    && call.name().equals(content.name()) && call.is(VIEW))) return false;
            // Release builds can remove diagnostic strings. Require both a reference to the
            // show-panel extension and the typed transition callback in that case.
            return code.strings.stream().anyMatch(s -> s.contains("EngagementPanelController"))
                    || (code.fields.stream().anyMatch(f -> f.isStatic() && dex.roots(SHOW).contains(f.owner()))
                    && code.calls.stream().anyMatch(call -> call.owner().equals(holder) && call.is("V", m.args().get(1))));
        }, "open_panel");
        String endpoint = full.args().get(0), transition = full.args().get(1);
        List<Method> delegates = methods.stream().filter(m -> full.args().size() == 4 && m.isPublic() && !m.isStatic()
                && m.is(holder, endpoint, transition) && dex.code(m).calls.stream().anyMatch(call ->
                call.owner().equals(controller) && call.name().equals(full.name()) && call.signature().equals(full.signature()))).toList();
        expect(delegates.size() <= 1, "open_delegate_ambiguous");
        Method open = delegates.isEmpty() ? full : delegates.get(0);
        Method register = only(methods, m -> {
            if (!m.isPublic() || m.isStatic() || !m.result().equals("V") || m.args().size() != 1) return false;
            String type = m.args().get(0);
            return type.startsWith("L") && dex.methods(holder).stream().anyMatch(h -> h.is(type))
                    && dex.code(m).calls.stream().anyMatch(call -> call.owner().equals(controller)
                    && call.args().size() > 1 && call.args().get(0).equals(type) && call.args().contains(endpoint));
        }, "register");
        String model = register.args().get(0);
        expect(dex.methods(page).stream().anyMatch(m -> m.is("V", model, endpoint)), "model_panel");
        Access access = new Access(find.name(), open.name(), content.name(), container.name(), state.name());
        return new Panel(page, controller, holder, register, full, open, id, ready, access);
    }

    private Header header(String page) {
        String header = only(dex.roots(HEADER), c -> dex.fields(c).stream().anyMatch(f -> f.type().equals(page)), "header");
        Method create = only(dex.methods(header), m -> m.is(VIEW, CONTEXT) && !m.isStatic(), "header_view");
        Code code = dex.code(create);
        Field root = only(code.fields.stream().distinct().toList(),
                f -> f.owner().equals(header) && f.type().equals(LINEAR), "header_root");
        // The primary title is the first text slot populated by the native header's view factory.
        Field title = code.fields.stream().filter(f -> f.owner().equals(header) && f.type().equals(TEXT))
                .findFirst().orElseThrow(() -> new Mismatch("header_text"));
        Field id = only(dex.fields(header), f -> !f.isStatic() && f.type().equals(STRING), "header_id");
        return new Header(name(header), create.name(), root.name(), title.name(), id.name());
    }

    private Tint tint(String controller, String holder) {
        Method round = only(dex.methods(controller), m -> m.is("V", GRADIENT, "I"), "round");
        Method style = only(dex.methods(controller), m -> m.is("V", holder) && dex.code(m).calls(controller, round.name()), "style");
        Method update = only(dex.roots(LAYOUT).stream().flatMap(c -> dex.methods(c).stream()).toList(),
                m -> m.args().size() == 9 && m.is("V", CONTEXT, "Z", "Z", "Z", "Z", VIEW, VIEW, m.args().get(7), "Z")
                        && m.isStatic() && dex.fields(controller).stream().anyMatch(f -> f.type().equals(m.args().get(7))), "tint");
        return new Tint(round.name(), style.name(), name(update.owner()), update.name(), name(update.args().get(7)));
    }

    private Tabs tabs() {
        Method create = only(dex.methods(TABBED), m -> m.args().size() == 3 && m.args().get(1).equals(VIEW)
                && m.args().get(2).equals(VIEW) && m.result().startsWith("L") && !m.isStatic(), "tab_create");
        String model = create.args().get(0);
        Code code = dex.code(create);
        var reads = code.fields.stream().distinct().toList();
        Field data = only(reads, f -> f.owner().equals(model) && f.type().equals(OBJECT), "tab_data");
        Field title = only(reads, f -> f.type().equals(STRING) && code.casts.contains(f.owner()), "tab_title");
        expect(dex.fields(create.result()).stream().anyMatch(f -> f.type().equals(model)), "tab_entry");
        Navigation navigation = optional("tab_navigation", () -> navigation(model, create.result()));
        String loading = optional("tab_loading", () -> only(dex.methods(TAB_LOADING),
                m -> m.is("V", "I") && !m.isStatic() && dex.code(m).calls(TAB_LOADING, "getChildAt")
                        && dex.code(m).calls(VIEW, "setVisibility"), "tab_loading").name());
        return new Tabs(name(model), create.name(), data.name(), title.name(), name(title.owner()), loading, navigation);
    }

    private Navigation navigation(String model, String entry) {
        Method select = only(dex.methods(TABBED), m -> m.is("V", "I") && !m.isStatic()
                && dex.code(m).casts.contains(entry) && dex.code(m).calls.stream()
                .anyMatch(call -> call.owner().equals(TAB_LAYOUT) && call.is("I")), "tab_select");
        Code code = dex.code(select);
        var calls = code.calls.stream().distinct().toList();
        var fields = code.fields.stream().distinct().toList();
        Method count = only(calls, m -> m.owner().equals(TAB_LAYOUT) && m.is("I"), "tab_count");
        Method tab = only(calls, m -> m.owner().equals(TAB_LAYOUT) && m.args().equals(List.of("I"))
                && m.result().startsWith("L"), "tab_at");
        Method entries = only(calls, m -> m.args().isEmpty() && dex.inherits(m.result(), "Ljava/util/List;")
                && fields.stream().anyMatch(f -> f.owner().equals(TABBED) && f.type().equals(m.owner())), "tab_entries");
        Field pager = only(fields, f -> f.owner().equals(TABBED) && f.type().equals(entries.owner()), "tab_pager");
        Field bar = only(fields, f -> f.owner().equals(TABBED) && f.type().equals(TAB_LAYOUT), "tab_bar");
        Field data = only(fields, f -> f.owner().equals(entry) && f.type().equals(model), "tab_model");
        Field header = only(fields, f -> f.owner().equals(tab.result()) && dex.inherits(f.type(), LINEAR)
                && code.calls(f.type(), "setEnabled"), "tab_header");
        Method init = only(dex.methods(entry), m -> m.name().equals("<init>")
                && m.is("V", VIEW, VIEW, VIEW, model), "entry_init");
        var views = dex.code(init).fields.stream().filter(f -> f.owner().equals(entry) && f.type().equals(VIEW)).toList();
        expect(views.size() == 3 && code.reads(entry, views.get(0).name()), "entry_views");
        return new Navigation(select.name(), pager.name(), entries.name(), bar.name(), count.name(), tab.name(),
                data.name(), views.get(2).name(), header.name());
    }

    private Snackbar snackbar() {
        List<Snackbar> results = new ArrayList<>();
        for (String owner : dex.roots(SNACKBAR)) {
            for (Method m : dex.methods(owner)) {
                if (m.isStatic() || !m.isPublic() || !m.result().equals("V") || m.args().size() != 1
                        || m.name().startsWith("<")) continue;
                String note = m.args().get(0);
                Code code = dex.code(m);
                if (code.calls.stream().noneMatch(c -> c.owner().equals(note) && c.is("Landroid/view/View$OnClickListener;"))
                        || code.calls.stream().noneMatch(c -> c.args().equals(List.of(VIEW, CHAR_SEQUENCE, "I")))) continue;
                // The main message is read before the optional action label, for both toast and snackbar.
                var messages = code.calls.stream().filter(c -> c.owner().equals(note) && c.is(CHAR_SEQUENCE)).toList();
                if (messages.isEmpty()) continue;
                Field context = only(code.fields.stream().distinct().toList(),
                        f -> f.owner().equals(owner) && f.type().equals(CONTEXT), "snack_context");
                results.add(new Snackbar(name(owner), m.name(), context.name(), name(note), messages.get(0).name()));
            }
        }
        return only(results, ignored -> true, "snackbar");
    }

    private ActionBar actionBar(Protocol protocol) {
        String elements = only(dex.roots(ELEMENTS), c -> true, "elements");
        Code init = dex.code(only(dex.methods(elements), m -> m.name().equals("<clinit>"), "elements_init"));
        expect(init.calls.stream().anyMatch(m -> m.name().equals("newSingularGeneratedExtension")
                && name(m.owner()).equals(protocol.base())), "elements_extension");
        Field ext = only(init.fields, f -> f.owner().equals(elements) && f.isStatic(), "elements_field");
        expect(name(dex.parent(ext.type())).equals(protocol.extension()), "elements_parent");
        List<String> defaults = init.fields.stream().filter(f -> f.type().equals(f.owner())).map(Field::type).distinct().toList();
        expect(defaults.size() >= 2, "elements_defaults");
        String renderer = defaults.get(0), bytes = defaults.get(1);
        Method render = only(dex.roots(BAR).stream().flatMap(c -> dex.methods(c).stream()).toList(),
                m -> m.is("V", renderer, "Z") && !m.isStatic() && dex.code(m).calls(GROUP, "removeAllViews"), "render");
        String presenter = render.owner();
        Field container = only(dex.code(render).fields.stream().distinct().toList(),
                f -> f.owner().equals(presenter) && f.type().equals(GROUP), "bar_container");
        var parsers = dex.methods(presenter).stream().filter(m -> m.args().equals(List.of(renderer))
                && m.result().startsWith("L") && !m.isStatic() && dex.code(m).reads(presenter, container.name())).toList();
        expect(parsers.size() <= 1, "bar_parser_ambiguous");
        Method read = only(dex.methods(dex.parent(renderer)), m -> m.is(OBJECT, dex.parent(ext.type())) && !m.isStatic(), "read_extension");
        Method unwrap = only(dex.methods(bytes), m -> !m.isStatic() && m.is("[B"), "bytes_read");
        Method wrap = only(dex.methods(bytes), m -> m.isStatic() && m.is(bytes, "[B") && m.isPublic()
                && dex.code(m).calls.stream().anyMatch(call -> call.name().equals("<init>") && call.is("V", "[B")), "bytes_wrap");
        return new ActionBar(name(presenter), container.name(), render.name(), parsers.isEmpty() ? null : parsers.get(0).name(),
                name(renderer), name(elements), ext.name(), name(bytes), unwrap.name(), wrap.name(), read.name());
    }
}
