package dev.ytmlyrics.hook;

/** Controller-independent metadata and queue contracts. A missing reader does not disable the queue. */
record HostPlaybackProfile(String publisher, String metadataBuilderMethod, String contributorField,
                           String contributor, String metadataBuilder, String metadataWriteMethod, String providerMethod,
                           String reader, String readerMethod, String endpoint, String contributorProvider,
                           String current, String descriptor, String descriptorEndpoint, String manager, Queue queue) {
    record Queue(String publisher, String publish, String context, String ownerProvider, String managerProvider,
                 String session, String compat, String platform, String window, String alternate,
                 String item, String queueId, String videoId, String title, String artist,
                 String idOwner, String platformOwner) {}

    HostPlaybackProfile withOptional(String typeReader, Queue resolvedQueue) {
        return new HostPlaybackProfile(publisher, metadataBuilderMethod, contributorField, contributor, metadataBuilder,
                metadataWriteMethod, providerMethod, typeReader, typeReader == null ? null : readerMethod, endpoint,
                contributorProvider, current, descriptor, descriptorEndpoint, manager, resolvedQueue);
    }

    private static HostPlaybackProfile builtIn(String publisher, String build, String field, String contributor,
                                               String builder, String write, String provider, String reader, String read,
                                               String endpoint, String queue, String context, String session,
                                               String item, boolean alternate) {
        return new HostPlaybackProfile(publisher, build, field, contributor, builder, write, provider, reader, read,
                endpoint, "c", "l", "n", "b", null, new Queue(queue, "j", context, "c", "b", session,
                "c", "a", "n", alternate ? "o" : null, item, "m", "t", "h", "g", null, null));
    }

    static final HostPlaybackProfile V941 = builtIn("acaf", "n", "n", "hey", "ek", "c", "hP",
            "hlk", "H", "ajrz", "heo", "j", "a", "hxg", false);
    static final HostPlaybackProfile V945 = builtIn("acgv", "s", "v", "hee", "ej", "c", "is",
            "hko", "I", "akda", "hdw", "j", "c", "hwj", true);
    static final HostPlaybackProfile V947 = builtIn("acia", "s", "w", "heh", "gxy", "i", "iI",
            "hkt", "A", "akdw", "hdz", "i", "c", "hwx", true);
    static final HostPlaybackProfile V949 = builtIn("acmx", "s", "w", "hfo", "ei", "c", "iS",
            "hlw", "B", "akkk", "hfg", "i", "c", "hyc", true);
    static final HostPlaybackProfile V950 = builtIn("acoh", "v", "v", "hff", "ej", "c", "iR",
            "hlr", "N", "aknd", "hex", "i", "c", "hxx", true);
}
