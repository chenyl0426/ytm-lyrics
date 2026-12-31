package dev.ytmlyrics.hook;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import static dev.ytmlyrics.hook.DexReader.*;

/** A short-lived, per-scan directory. Never extract host code to disk or enumerate loaded classes. */
final class DexIndex {
    private static final Pattern DEX_ENTRY = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");
    static final String VIEW = "Landroid/view/View;", GROUP = "Landroid/view/ViewGroup;";
    static final String STRING = "Ljava/lang/String;", OBJECT = "Ljava/lang/Object;";
    static final String CONTEXT = "Landroid/content/Context;", TEXT = "Landroid/widget/TextView;";
    static final String LINEAR = "Landroid/widget/LinearLayout;", GRADIENT = "Landroid/graphics/drawable/GradientDrawable;";
    static final String LOADING = "Lcom/google/android/libraries/youtube/rendering/ui/widget/loadingframe/LoadingFrameLayout;";
    static final String STICKY = "Lcom/google/android/libraries/youtube/rendering/ui/stickyheaders/StickyHeaderContainer;";
    static final String SESSION = "Landroid/media/session/MediaSession;";
    static final int SHOW_EXTENSION = 138681778, ELEMENTS_EXTENSION = 172660663;
    enum Anchor { CONTROLLER, PANEL, HEADER, LAYOUT, SNACKBAR, DRAWABLE, BAR, SHOW, ELEMENTS, METADATA, QUEUE, VIDEO_TYPE, WRITER }

    private record Source(File apk, String entry, int length) {}
    private record Location(Source source, int index, String parent, List<String> interfaces) {}
    private final Map<String, Location> classes = new HashMap<>();
    private final EnumMap<Anchor, Set<String>> candidates = new EnumMap<>(Anchor.class);
    private final Map<String, Members> decoded = new HashMap<>();
    private final Map<Method, Code> references = new HashMap<>();
    private final List<Method> readerCandidates = new ArrayList<>();
    private final byte[] buffer;
    private Source current;
    private DexReader reader;

    DexIndex(List<File> apks, BiConsumer<Integer, Integer> progress) throws IOException {
        List<Source> sources = new ArrayList<>();
        for (File apk : apks) {
            try (ZipFile zip = new ZipFile(apk)) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (!DEX_ENTRY.matcher(entry.getName()).matches()) continue;
                    long length = entry.getSize();
                    if (length < 112) throw new IOException("Truncated DEX header");
                    if (length > 24 * 1024 * 1024 || sources.size() >= 128)
                        throw new HostDiscovery.Mismatch("dex_size_limit");
                    sources.add(new Source(apk, entry.getName(), (int) length));
                }
            }
        }
        if (sources.isEmpty()) throw new IOException("No installed DEX");
        buffer = new byte[sources.stream().mapToInt(Source::length).max().orElseThrow()];
        for (int i = 0; i < sources.size(); i++) {
            Source source = sources.get(i);
            DexReader dex = read(source);
            Roots roots = new Roots(dex);
            for (int id = 0; id < dex.classCount; id++) {
                String name = dex.className(id);
                Location location = new Location(source, id, dex.parent(id), dex.interfaces(id));
                if (classes.put(name, location) != null) throw new IOException("Duplicate class definition");
                roots.inspect(name, id, location);
            }
            progress.accept(i + 1, sources.size());
        }
    }

    // Keep at most one decompressed DEX. Selected signatures are retained separately.
    private DexReader read(Source source) {
        if (current == source) return reader;
        current = null;
        reader = null;
        try (ZipFile zip = new ZipFile(source.apk())) {
            var entry = zip.getEntry(source.entry());
            if (entry == null || entry.getSize() != source.length()) throw new IOException("Host changed");
            try (var input = zip.getInputStream(entry)) {
                if (input.readNBytes(buffer, 0, source.length()) != source.length() || input.read() != -1)
                    throw new IOException("Truncated DEX");
            }
            reader = new DexReader(buffer, source.length());
            current = source;
            return reader;
        } catch (DexReader.UnsupportedVersion unsupported) {
            throw new HostDiscovery.Mismatch("dex_version_unsupported");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Set<String> roots(Anchor key) { return candidates.getOrDefault(key, Set.of()); }

    record Members(List<Field> fields, List<Method> methods) {}
    Members members(String type) {
        return decoded.computeIfAbsent(type, name -> {
            Location location = classes.get(name);
            if (location == null) return new Members(List.of(), List.of());
            DexReader dex = read(location.source());
            Members result = new Members(new ArrayList<>(), new ArrayList<>());
            dex.visit(location.index(), new DexReader.Visitor() {
                @Override public void field(int id, int flags) { result.fields().add(dex.field(id, flags)); }
                @Override public void method(int id, int flags, int code) { result.methods().add(dex.method(id, flags, code)); }
            });
            return result;
        });
    }

    List<Method> methods(String type) { return members(type).methods(); }
    List<Field> fields(String type) { return members(type).fields(); }
    String parent(String type) { return classes.containsKey(type) ? classes.get(type).parent() : null; }

    List<String> children(String base) {
        List<String> result = new ArrayList<>();
        classes.forEach((name, location) -> {
            if (base.equals(location.parent()) || location.interfaces().contains(base)) result.add(name);
        });
        return result;
    }

    boolean inherits(String name, String base) { return inherits(name, base, 0); }

    private boolean inherits(String name, String base, int depth) {
        if (name == null || depth > 20) return false;
        if (name.equals(base)) return true;
        Location location = classes.get(name);
        if (location == null) return false;
        if (inherits(location.parent(), base, depth + 1)) return true;
        for (String iface : location.interfaces()) if (inherits(iface, base, depth + 1)) return true;
        return false;
    }

    /** Only used after the endpoint type and the music-video enum have both been identified. */
    List<Method> readers(String from, String to) {
        return readerCandidates.stream().filter(m -> m.result().equals(to) && m.is(to, from)).toList();
    }

    record Provider(Field field, Method getter, String target) {}

    /** References in instruction order, with repeated reads retained. */
    static final class Code {
        final List<Method> calls = new ArrayList<>();
        final List<Field> fields = new ArrayList<>();
        final List<String> classes = new ArrayList<>(), casts = new ArrayList<>(), strings = new ArrayList<>();
        final List<Integer> integers = new ArrayList<>();
        final List<Provider> providers = new ArrayList<>();
        private Field provider;
        private Method getter;

        void reference(DexReader dex, int op, int id) {
            if (op <= 0x15) integers.add(id);
            else if (op <= 0x1b) strings.add(dex.string(id));
            else if (op == 0x1c) classes.add(dex.type(id));
            else if (op == 0x1f) {
                casts.add(dex.type(id));
                if (getter != null) providers.add(new Provider(provider, getter, dex.type(id)));
                getter = null;
            } else if (op >= 0x6e) {
                Method call = dex.method(id, 0, 0);
                calls.add(call);
                getter = provider != null && call.owner().equals(provider.type()) && call.is(OBJECT) ? call : null;
            } else if (op >= 0x52) {
                Field field = dex.field(id, op >= 0x60 ? 8 : 0);
                fields.add(field);
                provider = op == 0x54 ? field : null;
                getter = null;
            }
        }
        boolean calls(String owner, String name) {
            return calls.stream().anyMatch(m -> m.owner().equals(owner) && m.name().equals(name));
        }
        boolean reads(String owner, String name) {
            return fields.stream().anyMatch(f -> f.owner().equals(owner) && f.name().equals(name));
        }
    }

    Code code(Method method) {
        Code cached = references.get(method);
        if (cached != null) return cached;
        Code code = new Code();
        if (method.code() == 0) return code;
        DexReader dex = read(classes.get(method.owner()).source());
        dex.instructions(method.code(), (op, id) -> code.reference(dex, op, id));
        references.put(method, code);
        return code;
    }

    private final class Roots implements DexReader.Visitor, DexReader.Instruction {
        private final DexReader dex;
        private final int initializer, title, videoType, queueTitle, clickListener;
        private String owner;
        private boolean loading, sticky, linear, text, context, view, group, createsView, bar;
        private final List<String> lookupResults = new ArrayList<>(), openResults = new ArrayList<>();
        private boolean init, metadata, queue, snackbar;

        Roots(DexReader dex) {
            this.dex = dex;
            initializer = dex.stringIndex("<clinit>");
            title = dex.stringIndex("android.media.metadata.TITLE");
            videoType = dex.stringIndex("MUSIC_VIDEO_TYPE_ATV");
            queueTitle = dex.stringIndex("setQueueTitle");
            clickListener = dex.stringIndex("Landroid/view/View$OnClickListener;");
        }

        void inspect(String type, int id, Location location) {
            owner = type;
            loading = sticky = linear = text = context = view = group = createsView = bar = false;
            lookupResults.clear();
            openResults.clear();
            dex.visit(id, this);
            if (!lookupResults.isEmpty() && !java.util.Collections.disjoint(lookupResults, openResults)) {
                add(Anchor.CONTROLLER);
                members(type);
            }
            if (loading && sticky) add(Anchor.PANEL);
            if (linear && text && createsView) add(Anchor.HEADER);
            if (group && bar) {
                add(Anchor.BAR);
                members(type);
            }
            if ("Landroid/graphics/drawable/Drawable;".equals(location.parent())
                    && location.interfaces().contains("Lcom/facebook/litho/TextContent;")) add(Anchor.DRAWABLE);
        }

        private void add(Anchor anchor) {
            candidates.computeIfAbsent(anchor, ignored -> new LinkedHashSet<>()).add(owner);
        }

        @Override public void field(int id, int flags) {
            if ((flags & 8) != 0) return;
            switch (dex.fieldType(id)) {
                case LOADING -> loading = true;
                case STICKY -> sticky = true;
                case LINEAR -> linear = true;
                case TEXT -> text = true;
                case CONTEXT -> context = true;
                case VIEW -> view = true;
                case GROUP -> group = true;
            }
        }

        @Override public void method(int id, int flags, int code) {
            if (code == 0) return;
            Signature signature = dex.signature(id);
            List<String> args = signature.args();
            String result = signature.result();
            if ((flags & 9) == 1 && result.startsWith("L")) {
                if (args.size() == 1 && args.get(0).equals(STRING)) lookupResults.add(result);
                if ((args.size() == 2 || args.size() == 4) && args.get(0).startsWith("L")
                        && args.get(1).startsWith("L")) openResults.add(result);
            }
            if ((flags & 8) != 0 && args.size() == 1 && args.get(0).startsWith("L") && result.startsWith("L"))
                readerCandidates.add(dex.method(id, flags, code));
            init = metadata = queue = snackbar = false;
            if (args.isEmpty()) {
                init = dex.methodNameId(id) == initializer;
                metadata = title >= 0 && result.startsWith("L") && (flags & 8) == 0;
                queue = queueTitle >= 0 && context && result.equals("V") && (flags & 0x10008) == 0;
                if (init || metadata || queue) dex.instructions(code, this);
            } else if (clickListener >= 0 && context && view && args.size() == 1 && result.equals("V")
                    && args.get(0).startsWith("L") && (flags & 0x10008) == 0) {
                snackbar = true;
                dex.instructions(code, this);
            } else if (args.size() == 2 && result.equals("V")) {
                if (args.get(1).equals(OBJECT) && (flags & 9) == 1) add(Anchor.WRITER);
                if (group && args.get(0).startsWith("L") && args.get(1).equals("Z")) bar = true;
            } else if (args.size() == 1 && args.get(0).equals(CONTEXT) && result.equals(VIEW)) {
                createsView = true;
            } else if (args.size() == 9 && args.get(0).equals(CONTEXT) && args.get(5).equals(VIEW)
                    && args.get(6).equals(VIEW) && result.equals("V")) add(Anchor.LAYOUT);
        }

        @Override public void accept(int op, int value) {
            if (op == 0x1a || op == 0x1b) {
                if (metadata && value == title) add(Anchor.METADATA);
                if (init && value == videoType) add(Anchor.VIDEO_TYPE);
            } else if (init && op == 0x14) {
                if (value == SHOW_EXTENSION) add(Anchor.SHOW);
                if (value == ELEMENTS_EXTENSION) add(Anchor.ELEMENTS);
            } else if (queue && op >= 0x6e && dex.methodNameId(value) == queueTitle
                    && SESSION.equals(dex.methodOwner(value))) add(Anchor.QUEUE);
            else if (snackbar && op >= 0x6e && dex.signature(value).result().equals("Landroid/view/View$OnClickListener;"))
                add(Anchor.SNACKBAR);
        }
    }
}
