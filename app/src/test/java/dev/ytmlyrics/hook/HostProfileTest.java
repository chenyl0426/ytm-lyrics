package dev.ytmlyrics.hook;

import android.graphics.drawable.GradientDrawable;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.*;

public class HostProfileTest {
    private static ClassLoader without(String... names) {
        Set<String> hidden = Set.of(names);
        return new ClassLoader(HostProfileTest.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (hidden.contains(name)) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        };
    }

    @Test public void selects950WithFourArgumentOpenAndMatchingHeader() throws Exception {
        ClassLoader loader = getClass().getClassLoader();
        HostProfile profile = HostProfile.detect(loader, null);
        assertSame(HostProfile.V950, profile);
        assertEquals(4, profile.panelOpenMethod(loader).getParameterCount());
        profile.checkHeader(loader);
        Class<?> control = profile.type(loader, profile.controller());
        control.getDeclaredMethod(profile.round(), GradientDrawable.class, int.class);
        control.getDeclaredMethod(profile.style(), profile.type(loader, profile.holder()));
        assertEquals(HostProfile.V949.panelFields(), profile.panelFields());
        assertSame(HostPlaybackProfile.V950, profile.playback());
        assertEquals(profile.endpoint(), profile.playback().endpoint());
    }

    @Test public void fallsBackToTwoArgumentControllerWhenNewShapeIsIncomplete() throws Exception {
        ClassLoader loader = without("vpz");
        HostProfile profile = HostProfile.detect(loader, null);
        assertSame(HostProfile.V947, profile);
        assertEquals(2, profile.panelOpenMethod(loader).getParameterCount());
        assertSame(HostPlaybackProfile.V947, profile.playback());
    }

    @Test public void leavesNativePlayerAloneWhenNoPanelMatches() {
        assertNull(HostProfile.detect(without("vpr", "vkx"), null));
    }

    @Test public void unlistedVersionsDoNotBorrowPartialMappingsFromKnownPlayers() {
        ClassLoader loader = getClass().getClassLoader();
        assertNull(HostProfile.detect(loader, null, "future", 95051240));
        assertNull(HostProfile.detect(loader, null, "9.47.52", 94752240));
        assertSame(HostProfile.V950, HostProfile.detect(loader, null, "9.50.51", 95051240));
        assertNull(HostProfile.detect(without("vpz"), null, "9.50.51", 95051240));
    }

    @Test public void sameLabelWithDifferentBuildStillRequiresDiscovery() {
        ClassLoader loader = getClass().getClassLoader();
        assertNull(HostProfile.detect(loader, null, "9.50.51", 95051241));
        assertNull(HostProfile.detect(loader, null, "9.50.51", (1L << 32) + 95051240));
        assertNull(HostProfile.detect(loader, null, "", 95051240));
        assertSame(HostProfile.V947, HostProfile.detect(loader, null, "9.47.53", 94753240));
    }
}
