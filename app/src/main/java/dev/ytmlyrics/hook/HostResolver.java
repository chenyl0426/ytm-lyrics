package dev.ytmlyrics.hook;

import java.io.IOException;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

/** Separates the silent startup path from the foreground-only discovery work. */
final class HostResolver {
    interface Scanner { HostProfile scan() throws IOException; }
    interface Validator { HostProfile validate(HostProfile profile) throws ReflectiveOperationException; }
    interface Current { boolean unchanged() throws IOException; }
    interface Journal { void event(DiagnosticJournal.Event event, String detail, Throwable error); }
    record Result(HostProfile profile, boolean saved) {}

    private final HostCache cache;
    private final Validator validator;
    private final Current current;
    private final Journal journal;

    HostResolver(HostCache cache, Validator validator, Current current, Journal journal) {
        this.cache = cache;
        this.validator = validator;
        this.current = current;
        this.journal = journal;
    }

    /** Null asks the UI to start a scan. A confirmed mismatch is remembered for this install only. */
    Result cached() {
        try {
            HostCache.Entry entry = cache.read();
            if (entry == null) return null;
            if (entry.profile() != null && !entry.profile().equals(validator.validate(entry.profile()))) {
                journal.event(ADAPT_CACHE_REJECTED, "contract", null);
                return null;
            }
            if (!current.unchanged()) {
                journal.event(ADAPT_CACHE_REJECTED, "installation", null);
                return null;
            }
            if (entry.unsupported() != null) {
                journal.event(PROFILE_UNKNOWN, entry.unsupported(), null);
                return new Result(null, false);
            }
            journal.event(ADAPT_CACHE_HIT, null, null);
            return new Result(entry.profile(), true);
        } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError error) {
            journal.event(ADAPT_CACHE_REJECTED, "read", error);
        }
        return null;
    }

    Result discover(Scanner scanner, HostDiscovery.Progress progress) throws IOException, ReflectiveOperationException {
        // A playback service may have started hours before the first foreground window.
        if (!current.unchanged()) throw new IOException("Installation changed before discovery");
        HostProfile found;
        try { found = scanner.scan(); }
        catch (HostDiscovery.Mismatch mismatch) {
            journal.event(PROFILE_UNKNOWN, mismatch.getMessage(), null);
            if (current.unchanged()) save(new HostCache.Entry(null, mismatch.getMessage()));
            return new Result(null, false);
        }
        progress.stage(HostDiscovery.Stage.VERIFY, 0, 0);
        HostProfile verified = validator.validate(found);
        if (!current.unchanged()) throw new IOException("Installation changed during discovery");
        boolean saved = save(new HostCache.Entry(verified, null));
        return new Result(verified, saved);
    }

    private boolean save(HostCache.Entry entry) {
        try {
            cache.save(entry);
            journal.event(ADAPT_CACHE_SAVED, entry.profile() == null ? "unsupported" : "verified", null);
            return true;
        } catch (IOException | RuntimeException | LinkageError error) {
            // A read-only or full data partition must not disable an otherwise usable live hook.
            journal.event(ADAPT_CACHE_FAILED, null, error);
            return false;
        }
    }

    boolean claimRefresh(Result result) {
        if (!result.saved() || result.profile() == null) return false;
        try {
            return current.unchanged() && cache.claimRefresh(result.profile());
        } catch (IOException | RuntimeException | LinkageError e) {
            journal.event(ADAPT_CACHE_FAILED, "refresh", e);
            return false;
        }
    }
}
