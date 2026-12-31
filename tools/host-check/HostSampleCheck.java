package dev.ytmlyrics.hook;

import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;

import static org.objectweb.asm.Opcodes.*;

/**
 * Optional PC-only regression check. dexlib2 reads the original declarations independently.
 * ASM exposes signature-only JVM stubs to the exact same loader checks used in the app.
 * No host method bodies or initializers are copied or executed.
 */
public final class HostSampleCheck {
    static final class Signatures extends ClassLoader {
        private final Map<String, ClassDef> classes = new HashMap<>();
        private int dexCount;

        Signatures(List<File> installed) throws IOException {
            super(HostSampleCheck.class.getClassLoader());
            for (File apk : installed) {
                var container = DexFileFactory.loadDexContainer(apk, Opcodes.forApi(36));
                for (String entry : container.getDexEntryNames()) {
                    dexCount++;
                    for (ClassDef c : container.getEntry(entry).getDexFile().getClasses())
                        classes.put(Type.getType(c.getType()).getClassName(), c);
                }
            }
        }

        @Override protected Class<?> findClass(String binaryName) throws ClassNotFoundException {
            ClassDef c = classes.get(binaryName);
            if (c == null) throw new ClassNotFoundException(binaryName);
            ClassWriter stub = new ClassWriter(0);
            String parent = c.getSuperclass() == null ? "java/lang/Object" : Type.getType(c.getSuperclass()).getInternalName();
            String[] interfaces = c.getInterfaces().stream().map(t -> Type.getType(t).getInternalName()).toArray(String[]::new);
            stub.visit(V17, c.getAccessFlags() & 0xffff, binaryName.replace('.', '/'), null, parent, interfaces);
            for (var f : c.getFields()) stub.visitField(f.getAccessFlags() & 0xffff, f.getName(), f.getType(), null, null).visitEnd();
            for (var m : c.getMethods()) {
                if (m.getName().startsWith("<")) continue;
                String desc = "(" + String.join("", m.getParameterTypes()) + ")" + m.getReturnType();
                int flags = m.getAccessFlags() & 0xffff;
                var method = stub.visitMethod(flags, m.getName(), desc, null, null);
                if (!Modifier.isAbstract(flags) && !Modifier.isNative(flags)) {
                    method.visitCode();
                    method.visitInsn(ACONST_NULL);
                    method.visitInsn(ATHROW);
                    method.visitMaxs(1, Type.getArgumentsAndReturnSizes(desc) >> 2);
                }
                method.visitEnd();
            }
            stub.visitEnd();
            byte[] data = stub.toByteArray();
            return defineClass(binaryName, data, 0, data.length);
        }
    }

    private static void require(boolean valid, String description) {
        if (!valid) throw new AssertionError(description);
    }

    private static ClassLoader hiding(ClassLoader parent, String hidden) {
        return new ClassLoader(parent) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals(hidden)) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        };
    }

    // Discovered profiles also retain receiver types erased to Object by the original API.
    // Compare every pre-existing field recursively, and require the additional evidence.
    private static void compareKnown(Object actual, Object expected, String path) throws Exception {
        if (expected == null || !expected.getClass().isRecord()) {
            require(Objects.equals(actual, expected), "Baseline mismatch at " + path);
            return;
        }
        require(expected.getClass().isInstance(actual), "Missing record " + path);
        for (var part : expected.getClass().getRecordComponents()) {
            String field = path.isEmpty() ? part.getName() : path + "." + part.getName();
            Object value = part.getAccessor().invoke(actual);
            switch (field) {
                case "label" -> require("auto".equals(value), "Unexpected label");
                case "tabs.titleOwner", "playback.manager", "playback.queue.idOwner", "playback.queue.platformOwner" ->
                        require(value instanceof String name && !name.isBlank(), "No receiver for " + field);
                default -> compareKnown(value, part.getAccessor().invoke(expected), field);
            }
        }
    }

    /** Exercise signature drift without altering the sample or executing any host code. */
    private static void checkDrift(Signatures loader, HostCache cache, HostProfile p) throws Exception {
        var progress = new HostDiscovery.Progress() {
            @Override public void stage(HostDiscovery.Stage stage, int done, int total) {
                throw new AssertionError("Validation must not run discovery");
            }
        };
        var changed = new HostChecks(hiding(loader, p.panel()), progress);
        var stale = new HostResolver(cache, changed::validate, () -> true, (e, detail, error) -> {});
        require(stale.cached() == null, "Stale panel accepted");
        var noType = new HostChecks(hiding(loader, p.playback().reader()), progress).validate(p);
        require(noType.playback().reader() == null && p.playback().queue().equals(noType.playback().queue())
                && p.protocol().equals(noType.protocol()), "Type failure affected queue or panel");
        var noQueue = new HostChecks(hiding(loader, p.playback().queue().publisher()), progress).validate(p);
        require(noQueue.playback().queue() == null && p.playback().reader().equals(noQueue.playback().reader())
                && p.protocol().equals(noQueue.protocol()), "Queue failure affected type or panel");
        var noWire = new HostChecks(hiding(loader, p.protocol().bodyContent()), progress).validate(p);
        require(noWire.protocol() == null && noWire.actionBar() == null && p.panel().equals(noWire.panel())
                && p.playback().equals(noWire.playback()), "Changed panel protocol was not isolated");
        var noButton = new HostChecks(hiding(loader, p.actionBar().presenter()), progress).validate(p);
        require(noButton.actionBar() == null && p.protocol().equals(noButton.protocol())
                && p.playback().equals(noButton.playback()), "Action bar failure affected panel");
        for (String owner : List.of(p.playback().queue().idOwner(), p.playback().queue().platformOwner())) {
            var checks = new HostChecks(hiding(loader, owner), progress);
            var reduced = checks.validate(p);
            require(reduced.playback().queue() == null && p.playback().reader().equals(reduced.playback().reader()),
                    "Erased queue receiver not validated independently");
            var invalid = new HostResolver(cache, checks::validate, () -> true, (e, detail, error) -> {});
            require(invalid.cached() == null, "Stale queue receiver accepted");
        }
        var noManager = new HostChecks(hiding(loader, p.playback().manager()), progress).validate(p);
        require(noManager.playback().reader() == null && noManager.playback().queue() == null
                && p.protocol().equals(noManager.protocol()), "Manager mismatch not isolated");
        var noTabData = new HostChecks(hiding(loader, p.tabs().titleOwner()), progress).validate(p);
        require(noTabData.tabs() == null && p.protocol().equals(noTabData.protocol())
                && p.playback().equals(noTabData.playback()), "Tab title mismatch not isolated");
    }

    private static void verify(List<File> installed, File work, String version) throws Exception {
        var loader = new Signatures(installed);
        var stages = new ArrayList<HostDiscovery.Stage>();
        var progress = new HostDiscovery.Progress() {
            @Override public void stage(HostDiscovery.Stage stage, int done, int total) {
                if (done == 0) stages.add(stage);
                if (total != 0) require(total == loader.dexCount && done <= total, "Incorrect DEX count");
            }
            @Override public void skipped(String feature, String reason) {
                throw new AssertionError("Missing " + feature + " (" + reason + ")");
            }
        };
        var cache = new HostCache(work, HostCache.identity("com.google.android.apps.youtube.music",
                0, 0, installed, 0, new File(work, "module")));
        var checks = new HostChecks(loader, progress);
        var resolver = new HostResolver(cache, checks::validate, () -> true, (e, detail, error) -> {
            if (error != null) throw new AssertionError(e.toString(), error);
        });
        require(resolver.cached() == null, "Expected cold startup");
        long start = System.nanoTime();
        HostResolver.Result result = resolver.discover(() -> HostDiscovery.scan(installed, progress), progress);
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        HostProfile p = result.profile();
        require(result.saved() && p != null && p.label().equals("auto"), "No verified result");
        require(stages.equals(List.of(HostDiscovery.Stage.values())), "Incorrect stage order");
        require(p.actionBar() != null && p.protocol() != null && p.snackbar() != null && p.header() != null
                && p.tabs() != null && p.textDrawable() != null && p.tint() != null, "UI incomplete");
        require(p.playback() != null && p.playback().reader() != null && p.playback().queue() != null, "Playback incomplete");
        require(p.panelOpenMethod(loader).getParameterCount() == (p.panelOpenFlags() ? 4 : 2), "Wrong panel call");
        HostProfile builtIn = HostProfile.detect(loader, null);
        if (version.equals("9.51.51")) {
            require(builtIn == null, "Sample should exercise unknown host path");
            require(p.panelOpenFlags() && p.actionBar().parser() != null, "Missing four-argument entry or parser");
            require(!p.playback().queue().publish().equals(HostProfile.V950.playback().queue().publish()),
                    "Queue publisher method failed to follow host change");
        }
        if (version.equals("9.50.51")) {
            require(builtIn == HostProfile.V950, "Known host probe failed");
            compareKnown(p, builtIn, "");
        }
        if (version.equals("9.47.52")) {
            require(!p.panelOpenFlags() && p.actionBar().parser() == null, "Older delegate was lost");
            require(!p.access().container().equals(HostProfile.V947.access().container()), "Old container reused");
        }
        stages.clear();
        HostResolver.Result hit = resolver.cached();
        require(result.equals(hit) && stages.isEmpty(), "Cache replay failed");
        checkDrift(loader, cache, p);
        require(resolver.claimRefresh(result) && !resolver.claimRefresh(hit), "Refresh limit failed");
        System.out.printf("%s  %d APK(s), %d DEX, %d classes, %d ms cold (JVM), open=%d, parser=%s, cache=OK, drift=OK%n",
                version, installed.size(), loader.dexCount, loader.classes.size(), elapsed, p.panelOpenFlags() ? 4 : 2,
                p.actionBar().parser() != null);
    }

    public static void main(String[] args) throws Exception {
        Path work = Path.of(args[0]);
        for (int i = 1; i < args.length; i++) {
            File sample = new File(args[i]);
            Path dir = Files.createTempDirectory(work, "check-");
            List<File> installed = new ArrayList<>();
            try {
                if (sample.getName().endsWith(".apks")) {
                    try (var zip = new ZipFile(sample)) {
                        for (var item : zip.stream().filter(e -> e.getName().endsWith(".apk")).toList()) {
                            Path target = Files.createTempFile(dir, "split-", ".apk");
                            installed.add(target.toFile());
                            try (var input = zip.getInputStream(item)) { Files.copy(input, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
                        }
                    }
                } else installed.add(sample);
                String version = sample.getName().replaceFirst("^.*_", "").replaceFirst("\\.apks?$", "");
                verify(installed, dir.toFile(), version);
            } finally {
                // Only remove the scratch files created inside this unique directory.
                try (var paths = Files.walk(dir)) {
                    for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }
}
