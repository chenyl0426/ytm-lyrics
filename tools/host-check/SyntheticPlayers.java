package dev.ytmlyrics.hook;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.tools.ToolProvider;

/** Offline, original test fixtures. No installed app, host binaries or copied method bodies needed. */
final class SyntheticPlayers {
    private static final String LOADING = """
            package com.google.android.libraries.youtube.rendering.ui.widget.loadingframe;
            public class LoadingFrameLayout extends android.widget.FrameLayout {
                public LoadingFrameLayout(android.content.Context c) { super(c); }
                public void changeState(int i) { setVisibility(i); }
            }
            """;
    private static final String STICKY = """
            package com.google.android.libraries.youtube.rendering.ui.stickyheaders;
            public class StickyHeaderContainer extends android.widget.FrameLayout {
                public StickyHeaderContainer(android.content.Context c) { super(c); }
            }
            """;
    private static final String PAGE = """
            class @ implements Holder$ {
                public LoadingFrameLayout root$;
                public StickyHeaderContainer slot$;
                public View view$() { return root$; }
                public void ready$() { root$.changeState(2); }
                public void bind$(Data$ data, Target$ endpoint) {}
                public String id$() { return "test"; }
                public Data$ data$() { return null; }
                public void animate$(Transition$ t) {}
            }
            """;
    private static final String PLAYER = """
            package fixture$;
            import android.view.View;
            import com.google.android.libraries.youtube.rendering.ui.widget.loadingframe.LoadingFrameLayout;
            import com.google.android.libraries.youtube.rendering.ui.stickyheaders.StickyHeaderContainer;
            class Target$ {}
            class Data$ {}
            class Transition$ {}
            class Show$ { static Object marker = Integer.valueOf(#); }
            interface Holder$ {
                View view$();
                String id$();
                Data$ data$();
                void animate$(Transition$ t);
            }
            class Controller$ {
                Holder$ item;
                public Holder$ find$(String id) { return item; }
                public Holder$ present$(Target$ e, Transition$ t, boolean x, boolean y) {
                    item.animate$(t);
                    if (Show$.marker != null) item.view$().setEnabled(x);
                    return item;
                }
                public void register$(Data$ d) { store$(d, new Target$()); }
                public void store$(Data$ d, Target$ e) {}
                @
            }
            """;
    private static final String DELEGATE = """
            public Holder$ open$(Target$ e, Transition$ t) { return present$(e, t, false, false); }
            """;

    private static void verify(Path work, Path platform, String suffix, boolean delegated,
                               boolean conflict, boolean marker, String failure) throws Exception {
        String other = PAGE.replace("@", "Other$");
        if (!conflict) other = other.replace("implements Holder$", "");
        String source = (PLAYER.replace("@", delegated ? DELEGATE : "").replace("#", marker ? "138681778" : "42")
                + PAGE.replace("@", "Body$") + other).replace("$", suffix);
        Path input = Files.writeString(work.resolve("Players" + suffix + ".java"), source);
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler.run(null, null, null, "-cp", platform.toString(), "-d", work.toString(),
                input.toString(), work.resolve("LoadingFrameLayout.java").toString(),
                work.resolve("StickyHeaderContainer.java").toString()) != 0) throw new AssertionError("Fixture compile");

        // Split the two widget declarations and the obfuscated panel across two archives.
        Path widgets = work.resolve("widgets.zip"), app = work.resolve(suffix + ".zip");
        if (!Files.exists(widgets)) dex(work.resolve("com"), platform, widgets);
        dex(work.resolve("fixture" + suffix), platform, app);
        var files = List.of(app.toFile(), widgets.toFile());
        var loader = new HostSampleCheck.Signatures(files);
        var counts = new ArrayList<Integer>();
        HostDiscovery.Progress progress = (stage, done, total) -> { if (total != 0) counts.add(done); };
        HostProfile profile;
        try {
            profile = new HostChecks(loader, progress).validate(HostDiscovery.scan(files, progress));
        } catch (HostDiscovery.Mismatch mismatch) {
            if (!mismatch.getMessage().equals(failure)) throw mismatch;
            System.out.println("Synthetic " + suffix + " rejected as expected: " + failure);
            return;
        }
        if (failure != null || !counts.equals(List.of(1, 2)) || HostProfile.detect(loader, null) != null
                || !profile.panel().equals("fixture" + suffix + ".Body" + suffix)
                || !profile.access().open().equals((delegated ? "open" : "present") + suffix)
                || !profile.access().content().equals("view" + suffix)
                || !profile.access().container().equals("slot" + suffix)
                || profile.panelOpenFlags() == delegated || profile.protocol() != null || profile.playback() != null)
            throw new AssertionError("Unexpected fixture result " + profile);
        System.out.println("Synthetic " + suffix + " renamed, log-free, two DEX, open="
                + profile.panelOpenMethod(loader).getParameterCount() + ", native body only: OK");
    }

    private static void dex(Path classes, Path platform, Path output) throws Exception {
        try (var files = Files.walk(classes)) {
            D8.run(D8Command.builder().addLibraryFiles(platform)
                    .addProgramFiles(files.filter(f -> f.toString().endsWith(".class")).toList())
                    .setMinApiLevel(36).setOutput(output, OutputMode.DexIndexed).build());
        }
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory(Path.of(args[0]), "synthetic-");
        Path platform = Path.of(args[1]);
        try {
            Files.writeString(work.resolve("LoadingFrameLayout.java"), LOADING);
            Files.writeString(work.resolve("StickyHeaderContainer.java"), STICKY);
            verify(work, platform, "Amber", false, false, true, null);
            verify(work, platform, "Indigo", true, false, true, null);
            verify(work, platform, "Conflict", false, true, true, "panel_ambiguous");
            verify(work, platform, "Unrelated", false, false, false, "open_panel_missing");
        } finally {
            try (var files = Files.walk(work)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }
}
