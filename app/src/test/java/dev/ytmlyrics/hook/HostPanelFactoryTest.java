package dev.ytmlyrics.hook;

import org.junit.Test;

import static dev.ytmlyrics.hook.HostProfile.*;
import static org.junit.Assert.*;

/** A different set of field and method names exercises the discovered path all the way to the builder. */
public class HostPanelFactoryTest {
    public static class MessageStub {
        public static final MessageStub EMPTY = new MessageStub();
        public static final String SHOW_KEY = "show-panel";
        public int flags, kind, visual;
        public boolean enabled, retain, update;
        public String string;
        public Object content;
        public MessageStub header, body, command;
        public Builder createBuilder() { return new Builder(); }
    }

    public static class Builder {
        public MessageStub instance = new MessageStub();
        public void copyOnWrite() {}
        public MessageStub build() { return instance; }
        public void attach(String key, Object command) {
            assertEquals(MessageStub.SHOW_KEY, key);
            instance.command = (MessageStub) command;
        }
    }

    private HostPanelFactory factory() {
        String type = MessageStub.class.getName();
        var alternative = new Message(type, "EMPTY", null, 0, "kind", "content");
        var wire = new Protocol(type, Builder.class.getName(), String.class.getName(), "attach",
                new Message(type, "EMPTY", "flags", 12, "kind", "string"),
                new Message(type, "EMPTY", "flags", 16, "string", null),
                new Message(type, "EMPTY", "flags", 32, "content", null),
                alternative, alternative, type, "EMPTY", alternative, "SHOW_KEY", "EMPTY", "EMPTY",
                "flags", "kind", "content", "header", "body", "enabled",
                new PanelFields("visual", "retain", "update", 0x3f00));
        var p = new HostProfile("auto", null, null, null, null, true, type, type, null, null, null,
                null, null, null, null, null, null, wire, null, null);
        return new HostPanelFactory(getClass().getClassLoader(), p);
    }

    @Test public void createsNativePanelWithResolvedOneofsAndMasks() throws Exception {
        MessageStub model = (MessageStub) factory().model("同步歌词");
        assertEquals(18, model.kind);
        MessageStub id = (MessageStub) model.content;
        assertEquals(12, id.flags);
        assertEquals(1, id.kind);
        assertEquals(HostPanelFactory.ID, id.string);
        assertEquals(138681548, model.header.kind);
        MessageStub header = (MessageStub) model.header.content;
        assertEquals(32, header.flags);
        MessageStub text = (MessageStub) header.content;
        assertEquals(16, text.flags);
        assertEquals("同步歌词", text.string);
        assertEquals(49399797, model.body.kind);
        assertSame(MessageStub.EMPTY, model.body.content);
        assertEquals(0x3f00, model.flags);
        assertTrue(model.enabled && model.retain && model.update);
        assertEquals(95102, model.visual);
        assertEquals(0, MessageStub.EMPTY.flags);
    }

    @Test public void opensTheSameIdentifierThroughTheResolvedExtensionWriter() throws Exception {
        MessageStub endpoint = (MessageStub) factory().endpoint();
        assertEquals(10, endpoint.command.kind);
        MessageStub id = (MessageStub) endpoint.command.content;
        assertEquals(HostPanelFactory.ID, id.string);
        assertEquals(1, id.kind);
    }
}
