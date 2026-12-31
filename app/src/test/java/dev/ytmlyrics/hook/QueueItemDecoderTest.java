package dev.ytmlyrics.hook;

import org.junit.Test;
import dev.ytmlyrics.core.Song;
import static org.junit.Assert.*;

public class QueueItemDecoderTest {
    public static class QueueItem {
        public String t(){return "video-id";}
        public String h(){return "Song";}
        public String g(){return "Artist";}
    }
    @Test public void readsFixedHostContractWithoutInventingDurationOrUsingEphemeralQueueId() throws Exception {
        var song=QueueItemDecoder.read(new QueueItem(), null, HostPlaybackProfile.V950);
        assertEquals("video-id",song.id());assertEquals("Song",song.title());assertEquals("Artist",song.artist());
        assertEquals(0,song.durationMs());assertEquals("",song.album());
        assertEquals(Song.PlaybackType.UNKNOWN,song.playbackType());
    }
    @Test public void incompleteMetadataIsSkipped() throws Exception {
        assertNull(QueueItemDecoder.read(new QueueItem(){@Override public String g(){return null;}}, null, HostPlaybackProfile.V950));
    }

    public static class Descriptor { public Integer selected = 2; }
    public static class Item {
        public String video() { return "video"; }
        public String name() { return "Title"; }
        public String subtitle() { return ""; }
        public Descriptor chosen() { return new Descriptor(); }
    }
    public record Type(int getNumber) {}
    public static Type classify(Integer number) { return new Type(number); }

    @Test public void relocatedGettersFollowTheSelectedVideoInsteadOfOldNames() throws Exception {
        var q = new HostPlaybackProfile.Queue(null,null,null,null,null,null,null,null,null,null,
                null,null,"video","name","subtitle",null,null);
        var p = new HostPlaybackProfile(null,null,null,null,null,null,null,null,null,null,null,null,
                "chosen","selected",null,q);
        Song song = QueueItemDecoder.read(new Item(), getClass().getMethod("classify", Integer.class), p);
        assertEquals(Song.PlaybackType.VIDEO, song.playbackType());
        assertEquals("Title", song.title());
        assertEquals("video", song.id());
        assertNull(QueueItemDecoder.read(new Item(), null, p));
    }
}
