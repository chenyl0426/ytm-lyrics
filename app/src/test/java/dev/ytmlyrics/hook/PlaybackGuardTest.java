package dev.ytmlyrics.hook;

import android.media.session.PlaybackState;
import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackGuardTest {
    @Test public void unknownAndTransitionalStatesNeverAuthorizeRefresh() {
        var guard = new PlaybackGuard<Object>();
        Object session = new Object();
        guard.metadata(session);
        assertFalse(guard.idle());
        for (int state : new int[]{-1, PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
                PlaybackState.STATE_CONNECTING, PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_ERROR}) {
            guard.state(session, state);
            assertFalse(guard.idle());
        }
    }

    @Test public void allKnownSessionsMustBeIdle() {
        var guard = new PlaybackGuard<Object>();
        Object a = new Object(), b = new Object();
        guard.state(a, PlaybackState.STATE_PLAYING);
        guard.state(b, PlaybackState.STATE_PAUSED);
        assertFalse(guard.idle());
        guard.state(a, PlaybackState.STATE_STOPPED);
        guard.metadata(a);
        assertTrue(guard.idle());
    }

    @Test public void bothForegroundAndAudioChecksMustPassAtTheSameTime() {
        assertTrue(PlaybackGuard.mayRefresh(true, true, false, false, false, true));
        assertFalse(PlaybackGuard.mayRefresh(false, true, false, false, false, true));
        assertFalse(PlaybackGuard.mayRefresh(true, false, false, false, false, true));
        assertFalse(PlaybackGuard.mayRefresh(true, true, true, false, false, true));
        assertFalse(PlaybackGuard.mayRefresh(true, true, false, true, false, true));
        assertFalse(PlaybackGuard.mayRefresh(true, true, false, false, true, true));
        assertFalse(PlaybackGuard.mayRefresh(true, true, false, false, false, false));
    }
}
