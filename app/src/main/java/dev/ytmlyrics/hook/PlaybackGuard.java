package dev.ytmlyrics.hook;

import android.media.session.PlaybackState;
import java.util.WeakHashMap;

/** A second session becoming idle cannot authorize a refresh while another one is active. */
final class PlaybackGuard<T> {
    private final WeakHashMap<T, Integer> states = new WeakHashMap<>();

    synchronized void metadata(T session) { states.putIfAbsent(session, -1); }
    synchronized void state(T session, int value) { states.put(session, value); }

    synchronized boolean idle() {
        for (int value : states.values()) {
            if (value != PlaybackState.STATE_NONE && value != PlaybackState.STATE_STOPPED
                    && value != PlaybackState.STATE_PAUSED) return false;
        }
        return true;
    }

    static boolean mayRefresh(boolean sameWindow, boolean focused, boolean changing, boolean pictureInPicture,
                              boolean audioActive, boolean sessionsIdle) {
        return sameWindow && focused && !changing && !pictureInPicture && !audioActive && sessionsIdle;
    }
}
