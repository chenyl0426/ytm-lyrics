package dev.ytmlyrics.hook;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;
import static org.junit.Assert.*;

public class HostResolverTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final List<DiagnosticJournal.Event> events = new ArrayList<>();
    private final List<HostDiscovery.Stage> stages = new ArrayList<>();
    private final HostDiscovery.Progress progress = (stage, done, total) -> stages.add(stage);

    private HostCache cache(String key) { return new HostCache(temp.getRoot(), key); }
    private HostResolver resolver(HostCache cache, HostResolver.Validator validator, boolean current) {
        return new HostResolver(cache, validator, () -> current, (e, detail, error) -> events.add(e));
    }

    @Test public void fixedCodecPreservesBothControllerShapesAndOptionalParsers() throws Exception {
        var cache = cache("same");
        for (var profile : List.of(HostProfile.V941, HostProfile.V945, HostProfile.V947, HostProfile.V949, HostProfile.V950)) {
            var entry = new HostCache.Entry(profile, null);
            cache.save(entry);
            assertEquals(entry, cache("same").read());
            assertNull(cache("different").read());
        }
    }

    @Test public void identityCoversHostVersionUpdateSplitSetAndModuleWithoutOrderingSplits() throws Exception {
        File base = temp.newFile(), split = temp.newFile(), module = temp.newFile();
        var apks = List.of(base, split);
        String initial = HostCache.identity("ytm", 1, 5, apks, 26, module);
        assertEquals(initial, HostCache.identity("ytm", 1, 5, List.of(split, base), 26, module));
        assertNotEquals(initial, HostCache.identity("ytm", 2, 5, apks, 26, module));
        assertNotEquals(initial, HostCache.identity("ytm", 1, 6, apks, 26, module));
        assertNotEquals(initial, HostCache.identity("ytm", 1, 5, List.of(base), 26, module));
        assertNotEquals(initial, HostCache.identity("ytm", 1, 5, apks, 27, module));
        Files.write(split.toPath(), new byte[]{1, 2, 3});
        String next = HostCache.identity("ytm", 1, 5, apks, 26, module);
        assertNotEquals(initial, next);
        Files.write(module.toPath(), new byte[]{4});
        assertNotEquals(next, HostCache.identity("ytm", 1, 5, apks, 26, module));
    }

    private static HostProfile renamedController(String name) {
        var p = HostProfile.V950;
        return new HostProfile("auto", name, p.panel(), p.holder(), p.transition(), p.panelOpenFlags(), p.model(),
                p.endpoint(), p.register(), p.panelId(), p.ready(), p.access(), p.header(), p.tint(), p.tabs(),
                p.textDrawable(), p.snackbar(), p.protocol(), p.actionBar(), p.playback());
    }

    @Test public void generatedAndUnicodeNamesRoundTripAndInvalidWritesPreserveTheLastGoodRecord() throws Exception {
        var cache = cache("unicode");
        var entry = new HostCache.Entry(renamedController("a.播放器$-Synthetic0"), null);
        cache.save(entry);
        assertEquals(entry, cache.read());
        for (String invalid : List.of("a/b", "", "x".repeat(257), "line\nbreak")) {
            assertThrows(IOException.class, () -> cache.save(new HostCache.Entry(renamedController(invalid), null)));
            assertEquals(entry, cache.read());
        }
    }

    @Test public void hotStartupRevalidatesWithoutShowingProgressOrScanning() throws Exception {
        var checks = new AtomicInteger();
        var resolver = resolver(cache("current"), profile -> { checks.incrementAndGet(); return profile; }, true);
        assertNull(resolver.cached());
        var result = resolver.discover(() -> HostProfile.V950, progress);
        assertEquals(List.of(HostDiscovery.Stage.VERIFY), stages);
        stages.clear();
        assertEquals(result, resolver.cached());
        assertEquals(2, checks.get());
        assertTrue(stages.isEmpty());
        assertEquals(List.of(ADAPT_CACHE_SAVED, ADAPT_CACHE_HIT), events);
    }

    @Test public void changedSignatureOrMissingOptionalHookForcesReacquisition() throws Exception {
        HostCache cache = cache("current");
        cache.save(new HostCache.Entry(HostProfile.V950, null));
        assertNull(resolver(cache, p -> { throw new NoSuchFieldException(); }, true).cached());
        assertNull(resolver(cache, p -> { throw new NoClassDefFoundError(); }, true).cached());
        assertNull(resolver(cache, p -> HostProfile.V949, true).cached());
        assertEquals(List.of(ADAPT_CACHE_REJECTED, ADAPT_CACHE_REJECTED, ADAPT_CACHE_REJECTED), events);
    }

    @Test public void corruptionTruncationOversizeAndRebuild() throws Exception {
        HostCache cache = cache("current");
        var resolver = resolver(cache, p -> p, true);
        var original = resolver.discover(() -> HostProfile.V950, progress);
        var path = temp.getRoot().toPath().resolve("dev.ytmlyrics.host/bindings");
        byte[] bytes = Files.readAllBytes(path);
        bytes[bytes.length - 2] ^= 1;
        for (byte[] invalid : List.of(bytes, new byte[3], new byte[17000])) {
            Files.write(path, invalid);
            assertNull(resolver.cached());
            assertFalse(resolver.claimRefresh(original));
        }
        var repaired = resolver.discover(() -> HostProfile.V947, progress);
        assertEquals(repaired, resolver.cached());
        assertFalse(resolver.claimRefresh(original));
    }

    @Test public void ambiguousResultIsRememberedOnlyUntilInstallationChanges() throws Exception {
        var resolver = resolver(cache("one"), profile -> { fail("A guess should not be validated"); return profile; }, true);
        HostResolver.Result rejected = resolver.discover(() -> {
            throw new HostDiscovery.Mismatch("panel_ambiguous");
        }, progress);
        assertNull(rejected.profile());
        assertFalse(resolver.claimRefresh(rejected));
        assertEquals(rejected, resolver.cached());
        assertTrue(stages.isEmpty());
        assertNull(cache("two").read());
    }

    @Test public void transientFailuresAndMidScanUpdatesDoNotPoisonNextStartup() throws Exception {
        var unchanged = new AtomicBoolean(true);
        var first = new HostResolver(cache("install"), p -> p, unchanged::get, (e, d, err) -> events.add(e));
        assertThrows(IOException.class, () -> first.discover(() -> {
            unchanged.set(false);
            return HostProfile.V950;
        }, progress));
        assertNull(cache("install").read());
        unchanged.set(true);
        assertThrows(IOException.class, () -> first.discover(() -> { throw new IOException(); }, progress));
        var second = resolver(cache("install"), p -> { throw new ClassNotFoundException(); }, true);
        assertThrows(ClassNotFoundException.class, () -> second.discover(() -> HostProfile.V947, progress));
        assertNull(second.cached());
    }

    @Test public void staleBackgroundProcessDoesNotReadOldApksOrReusePositiveOrNegativeResults() throws Exception {
        var cache = cache("old");
        var stale = resolver(cache, p -> p, false);
        cache.save(new HostCache.Entry(HostProfile.V950, null));
        assertNull(stale.cached());
        cache.save(new HostCache.Entry(null, "panel_missing"));
        assertNull(stale.cached());
        assertThrows(IOException.class, () -> stale.discover(() -> {
            throw new AssertionError("Should not open obsolete APKs");
        }, progress));
        assertTrue(stages.isEmpty());
        assertEquals(List.of(ADAPT_CACHE_REJECTED, ADAPT_CACHE_REJECTED), events);
    }

    @Test public void diskFailureAllowsLiveInstallButNeverRefreshes() throws Exception {
        var resolver = resolver(new HostCache(temp.newFile(), "full"), p -> p, true);
        var result = resolver.discover(() -> HostProfile.V950, progress);
        assertSame(HostProfile.V950, result.profile());
        assertFalse(result.saved());
        assertFalse(resolver.claimRefresh(result));
        assertTrue(events.contains(ADAPT_CACHE_FAILED));
    }

    @Test public void refreshClaimSurvivesAppRestartAndRebuiltCache() throws Exception {
        var resolver = resolver(cache("first"), p -> p, true);
        var result = resolver.discover(() -> HostProfile.V950, progress);
        assertFalse(resolver(cache("first"), p -> p, false).claimRefresh(result));
        assertTrue(resolver.claimRefresh(result));
        var next = resolver(cache("first"), p -> p, true);
        assertFalse(next.claimRefresh(next.cached()));
        assertFalse(next.claimRefresh(next.discover(() -> HostProfile.V950, progress)));
        var updated = resolver(cache("second"), p -> p, true);
        assertTrue(updated.claimRefresh(updated.discover(() -> HostProfile.V949, progress)));
    }

    @Test public void concurrentClaimsHaveOneWinner() throws Exception {
        var cache = cache("race");
        cache.save(new HostCache.Entry(HostProfile.V950, null));
        var pool = Executors.newFixedThreadPool(4);
        try {
            var tasks = new ArrayList<java.util.concurrent.Callable<Boolean>>();
            for (int i = 0; i < 12; i++) tasks.add(() -> cache("race").claimRefresh(HostProfile.V950));
            int successes = 0;
            for (var result : pool.invokeAll(tasks)) if (result.get()) successes++;
            assertEquals(1, successes);
        } finally { pool.shutdownNow(); }
    }
}
