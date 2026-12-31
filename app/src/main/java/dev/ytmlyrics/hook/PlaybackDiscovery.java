package dev.ytmlyrics.hook;

import java.util.ArrayList;
import java.util.List;

import static dev.ytmlyrics.hook.DexIndex.*;
import static dev.ytmlyrics.hook.DexIndex.Anchor.*;
import static dev.ytmlyrics.hook.DexReader.*;
import static dev.ytmlyrics.hook.HostDiscovery.*;

/** Follow metadata publication back to the selected item, then join the queue by manager and session. */
final class PlaybackDiscovery {
    private static final String LIST = "Ljava/util/List;";
    private final DexIndex dex;
    private final Progress progress;

    PlaybackDiscovery(DexIndex dex, Progress progress) {
        this.dex = dex;
        this.progress = progress;
    }

    HostPlaybackProfile resolve(String endpoint) {
        Method publisher = only(dex.roots(METADATA).stream().flatMap(c -> dex.methods(c).stream()).toList(), m -> {
            if (!m.args().isEmpty() || !m.result().startsWith("L") || m.isStatic()) return false;
            return dex.code(m).strings.containsAll(List.of("android.media.metadata.TITLE",
                    "android.media.metadata.ARTIST", "android.media.metadata.DURATION"));
        }, "metadata");
        String builder = publisher.result();
        Code metadata = dex.code(publisher);
        Method write = only(metadata.calls.stream().distinct().toList(), m -> m.owner().equals(builder)
                && m.is("V", STRING, "J"), "metadata_write");
        Method writer = only(dex.methods(builder), m -> m.name().equals(write.name()) && m.signature().equals(write.signature())
                && !m.isStatic(), "long_writer");
        expect(dex.code(writer).calls("Landroid/os/Bundle;", "putLong"), "long_storage");
        Method contribute = only(metadata.calls, m -> m.args().size() == 2 && m.args().get(0).equals(builder)
                && m.result().equals("V"), "contribution");
        Field delegate = only(metadata.fields.stream().distinct().toList(),
                f -> f.owner().equals(publisher.owner()) && f.type().equals(contribute.owner()), "delegate");
        Selected selected = selectedItem(contribute, endpoint);
        Method reader = null;
        try {
            String video = only(dex.roots(VIDEO_TYPE), c -> dex.methods(c).stream()
                    .anyMatch(m -> m.name().equals("getNumber") && m.is("I") && m.isPublic()), "video_enum");
            Method initializer = only(dex.methods(video), m -> m.name().equals("<clinit>"), "enum_init");
            expect(dex.code(initializer).strings.containsAll(List.of("MUSIC_VIDEO_TYPE_ATV", "MUSIC_VIDEO_TYPE_OMV")), "video_labels");
            reader = only(dex.readers(endpoint, video), m -> dex.code(m).calls.stream()
                    .anyMatch(call -> call.owner().equals(video) && call.is(video, "I")), "type_reader");
        } catch (Mismatch e) { progress.skipped("type", e.getMessage()); }
        HostPlaybackProfile.Queue queue = null;
        try { queue = queue(publisher.owner(), selected); }
        catch (Mismatch e) { progress.skipped("queue", e.getMessage()); }
        return new HostPlaybackProfile(name(publisher.owner()), publisher.name(), delegate.name(),
                name(selected.contributor), name(builder), write.name(), selected.provider.getter().name(),
                reader == null ? null : name(reader.owner()), reader == null ? null : reader.name(),
                name(endpoint), selected.provider.field().name(), selected.current.name(),
                selected.descriptor.name(), selected.endpoint.name(), name(selected.current.owner()), queue);
    }

    private record Selected(String contributor, Provider provider, Method current,
                            Method descriptor, Field endpoint) {}

    private Selected selectedItem(Method contribution, String endpoint) {
        List<Selected> matches = new ArrayList<>();
        for (String implementation : dex.children(contribution.owner())) {
            for (Method method : dex.methods(implementation)) {
                if (!method.name().equals(contribution.name()) || !method.signature().equals(contribution.signature())) continue;
                Code code = dex.code(method);
                for (Provider provider : code.providers.stream().distinct().toList()) {
                    if (!provider.field().owner().equals(implementation)) continue;
                    for (Method current : code.calls.stream().distinct().toList()) {
                        if (!current.owner().equals(provider.target()) || !current.args().isEmpty()
                                || !current.result().startsWith("L")) continue;
                        List<Method> item = dex.methods(current.result());
                        for (Method descriptor : item) {
                            if (!descriptor.isPublic() || !descriptor.args().isEmpty() || !descriptor.result().startsWith("L")) continue;
                            List<Field> fields = dex.fields(descriptor.result()).stream()
                                    .filter(f -> !f.isStatic() && f.type().equals(endpoint)).toList();
                            if (fields.size() != 1) continue;
                            matches.add(new Selected(implementation, provider, current, descriptor, fields.get(0)));
                        }
                    }
                }
            }
        }
        return only(matches, ignored -> true, "selected_item");
    }

    private HostPlaybackProfile.Queue queue(String publisher, Selected selected) {
        String manager = selected.current.owner();
        // A new String getter may make the ID ambiguous without changing the selected endpoint.
        Method videoId = only(dex.methods(selected.current.result()),
                m -> m.isPublic() && !m.isStatic() && m.is(STRING), "video_id");
        Method publish = only(dex.roots(QUEUE).stream().flatMap(c -> dex.methods(c).stream()).toList(), m -> {
            if (m.isStatic() || !m.is("V") || m.name().startsWith("<")) return false;
            Code code = dex.code(m);
            return code.calls(SESSION, "setQueueTitle") && code.casts.contains(publisher)
                    && code.casts.contains(manager) && code.calls("Landroid/support/v4/media/session/MediaSessionCompat$QueueItem;", "<init>");
        }, "queue");
        Code code = dex.code(publish);
        var fields = code.fields.stream().distinct().toList();
        var calls = code.calls.stream().distinct().toList();
        Field context = only(fields, f -> f.owner().equals(publish.owner()) && f.type().equals(CONTEXT), "queue_context");
        var providers = code.providers.stream().distinct().filter(p -> p.field().owner().equals(publish.owner())
                && p.getter().name().equals(selected.provider.getter().name())).toList();
        Provider owner = only(providers, p -> p.target().equals(publisher), "queue_owner");
        Provider source = only(providers, p -> p.target().equals(manager), "queue_manager");
        Field session = only(fields, f -> f.owner().equals(publisher) && !f.isStatic(), "session");
        Field compat = only(fields, f -> f.owner().equals(session.type()) && f.type().equals(OBJECT), "session_compat");
        Field platform = only(fields, f -> f.type().equals(SESSION) && code.casts.contains(f.owner()), "session_platform");
        // Some builds inline setQueue, others delegate it to the MediaSessionCompat wrapper.
        boolean setQueue = code.calls(SESSION, "setQueue") || dex.methods(session.type()).stream()
                .anyMatch(m -> m.is("V", LIST) && code.calls(session.type(), m.name()) && dex.code(m).calls(SESSION, "setQueue"));
        expect(setQueue, "queue_sink");
        Method window = only(calls, m -> m.owner().equals(manager) && m.is(LIST), "queue_window");
        List<Method> alternates = calls.stream().filter(m -> m.owner().equals(manager) && m.is(LIST, "I")).toList();
        expect(alternates.size() <= 1, "queue_alternate_ambiguous");
        Method queueId = only(calls, m -> m.is("J") && dex.inherits(m.owner(), selected.current.result()), "queue_id");
        // The queue publisher reads title then subtitle for MediaDescriptionCompat. Require both
        // getters on the same item interface and concrete items implementing the selected-item API.
        List<Method> text = calls.stream().filter(m -> m.is(STRING) && code.casts.contains(m.owner())).toList();
        expect(text.size() == 2 && text.get(0).owner().equals(text.get(1).owner()), "queue_text");
        String item = text.get(0).owner();
        var models = dex.children(item).stream().filter(c -> dex.inherits(c, queueId.owner())).toList();
        expect(!models.isEmpty(), "queue_item");
        for (String model : models) {
            for (Method contract : List.of(queueId, videoId, selected.descriptor, text.get(0), text.get(1))) {
                expect(dex.methods(model).stream().anyMatch(m -> m.name().equals(contract.name()) && m.isPublic()
                        && m.signature().equals(contract.signature())), "queue_contract");
            }
        }
        return new HostPlaybackProfile.Queue(name(publish.owner()), publish.name(), context.name(),
                owner.field().name(), source.field().name(), session.name(), compat.name(), platform.name(),
                window.name(), alternates.isEmpty() ? null : alternates.get(0).name(), name(item), queueId.name(),
                videoId.name(), text.get(0).name(), text.get(1).name(), name(queueId.owner()), name(platform.owner()));
    }
}
