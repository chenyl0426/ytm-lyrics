package dev.ytmlyrics.hook;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.regex.Pattern;

import static dev.ytmlyrics.hook.HostProfile.*;

/**
 * Fixed wire order for HostCache.SCHEMA. D8 can strip record metadata, so the cache does
 * not depend on record reflection, Java object serialization or class names supplied by a file.
 */
final class ProfileCodec {
    private static final Pattern BINDING = Pattern.compile("[\\p{L}\\p{N}\\p{M}_.$-]+");
    private ProfileCodec() {}

    static void write(DataOutputStream out, HostCache.Entry entry) throws IOException {
        HostProfile h = entry.profile();
        out.writeBoolean(h != null);
        if (h == null) { out.writeUTF(entry.unsupported()); return; }
        names(out, h.label(), h.controller(), h.panel(), h.holder(), h.transition());
        out.writeBoolean(h.panelOpenFlags());
        names(out, h.model(), h.endpoint(), h.register(), h.panelId(), h.ready());
        Access a = h.access();
        names(out, a.find(), a.open(), a.content(), a.container(), a.loadingState());
        Header title = h.header();
        if (present(out, title)) names(out, title.type(), title.create(), title.root(), title.title(), title.id());
        Tint tint = h.tint();
        if (present(out, tint)) names(out, tint.round(), tint.style(), tint.layout(), tint.update(), tint.flags());
        Tabs tabs = h.tabs();
        if (present(out, tabs)) {
            names(out, tabs.model(), tabs.create(), tabs.data(), tabs.title(), tabs.titleOwner(), tabs.loading());
            Navigation nav = tabs.navigation();
            if (present(out, nav)) names(out, nav.select(), nav.pager(), nav.entries(), nav.bar(), nav.count(),
                    nav.tab(), nav.entryModel(), nav.entryContent(), nav.header());
        }
        names(out, h.textDrawable());
        Snackbar s = h.snackbar();
        if (present(out, s)) names(out, s.type(), s.show(), s.context(), s.notification(), s.text());
        if (present(out, h.protocol())) protocol(out, h.protocol());
        ActionBar bar = h.actionBar();
        if (present(out, bar)) names(out, bar.presenter(), bar.container(), bar.render(), bar.parser(), bar.renderer(),
                bar.elements(), bar.elementsField(), bar.bytes(), bar.unwrap(), bar.wrap(), bar.read());
        HostPlaybackProfile b = h.playback();
        if (present(out, b)) {
            names(out, b.publisher(), b.metadataBuilderMethod(), b.contributorField(), b.contributor(),
                    b.metadataBuilder(), b.metadataWriteMethod(), b.providerMethod(), b.reader(), b.readerMethod(),
                    b.endpoint(), b.contributorProvider(), b.current(), b.descriptor(), b.descriptorEndpoint(), b.manager());
            HostPlaybackProfile.Queue q = b.queue();
            if (present(out, q)) names(out, q.publisher(), q.publish(), q.context(), q.ownerProvider(),
                    q.managerProvider(), q.session(), q.compat(), q.platform(), q.window(), q.alternate(),
                    q.item(), q.queueId(), q.videoId(), q.title(), q.artist(), q.idOwner(), q.platformOwner());
        }
    }

    private static boolean present(DataOutputStream out, Object value) throws IOException {
        out.writeBoolean(value != null);
        return value != null;
    }

    private static void names(DataOutputStream out, String... names) throws IOException {
        for (String name : names) out.writeUTF(name == null ? "" : checked(name));
    }

    private static String checked(String name) throws IOException {
        if (name.length() > 256 || !BINDING.matcher(name).matches()) throw new IOException("Invalid binding");
        return name;
    }

    private static void protocol(DataOutputStream out, Protocol p) throws IOException {
        names(out, p.base(), p.builder(), p.extension(), p.write());
        for (Message msg : new Message[]{p.identifier(), p.text(), p.headerContent(), p.header(), p.body(), p.show()}) {
            names(out, msg.type(), msg.instance(), msg.bits());
            out.writeInt(msg.mask());
            names(out, msg.value(), msg.other());
        }
        names(out, p.bodyContent(), p.emptyBody(), p.showExtension(), p.defaultEndpoint(), p.defaultModel(),
                p.presence(), p.idCase(), p.idValue(), p.headerField(), p.bodyField(), p.enabled());
        PanelFields f = p.fields();
        names(out, f.visualElementType(), f.retainOnCleanup(), f.updateRegisteredPanel());
        out.writeInt(f.presenceBits());
    }

    static HostCache.Entry read(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return new HostCache.Entry(null, in.readUTF());
        return new HostCache.Entry(new Reader(in).profile(), null);
    }

    private record Reader(DataInputStream in) {
        private String name() throws IOException {
            String value = in.readUTF();
            return value.isEmpty() ? null : checked(value);
        }

        HostProfile profile() throws IOException {
            return new HostProfile(name(), name(), name(), name(), name(), in.readBoolean(),
                    name(), name(), name(), name(), name(),
                    new Access(name(), name(), name(), name(), name()),
                    in.readBoolean() ? new Header(name(), name(), name(), name(), name()) : null,
                    in.readBoolean() ? new Tint(name(), name(), name(), name(), name()) : null,
                    in.readBoolean() ? tabs() : null,
                    name(), in.readBoolean() ? new Snackbar(name(), name(), name(), name(), name()) : null,
                    in.readBoolean() ? protocol() : null,
                    in.readBoolean() ? new ActionBar(name(), name(), name(), name(), name(), name(),
                            name(), name(), name(), name(), name()) : null,
                    in.readBoolean() ? playback() : null);
        }

        private Tabs tabs() throws IOException {
            return new Tabs(name(), name(), name(), name(), name(), name(),
                    in.readBoolean() ? new Navigation(name(), name(), name(), name(), name(), name(), name(), name(), name()) : null);
        }

        private Message message() throws IOException {
            return new Message(name(), name(), name(), in.readInt(), name(), name());
        }

        private Protocol protocol() throws IOException {
            String base = name(), builder = name(), extension = name(), write = name();
            Message id = message(), text = message(), headerValue = message(), header = message(),
                    body = message(), show = message();
            return new Protocol(base, builder, extension, write, id, text, headerValue, header, body,
                    name(), name(), show, name(), name(), name(), name(), name(), name(), name(), name(), name(),
                    new PanelFields(name(), name(), name(), in.readInt()));
        }

        private HostPlaybackProfile playback() throws IOException {
            return new HostPlaybackProfile(name(), name(), name(), name(), name(), name(), name(), name(),
                    name(), name(), name(), name(), name(), name(), name(),
                    in.readBoolean() ? new HostPlaybackProfile.Queue(name(), name(), name(), name(), name(),
                            name(), name(), name(), name(), name(), name(), name(), name(), name(), name(),
                            name(), name()) : null);
        }
    }
}
