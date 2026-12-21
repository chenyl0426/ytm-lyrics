package dev.ytmlyrics.hook;

/** The optional metadata and queue seams can drift independently of the lyrics UI. */
record HostPlaybackProfile(String publisher, String metadataBuilderMethod, String contributorField,
                           String contributor, String metadataBuilder, String metadataWriteMethod, String providerMethod,
                           String reader, String readerMethod, String endpoint, String queuePublisher,
                           String queueContextField, String sessionField, String queueItemMetadata,
                           boolean alternateQueueWindow) {
    static final HostPlaybackProfile V941 = new HostPlaybackProfile("acaf", "n", "n", "hey", "ek", "c", "hP",
            "hlk", "H", "ajrz", "heo", "j", "a", "hxg", false);
    static final HostPlaybackProfile V945 = new HostPlaybackProfile("acgv", "s", "v", "hee", "ej", "c", "is",
            "hko", "I", "akda", "hdw", "j", "c", "hwj", true);
    static final HostPlaybackProfile V947 = new HostPlaybackProfile("acia", "s", "w", "heh", "gxy", "i", "iI",
            "hkt", "A", "akdw", "hdz", "i", "c", "hwx", true);
    static final HostPlaybackProfile V949 = new HostPlaybackProfile("acmx", "s", "w", "hfo", "ei", "c", "iS",
            "hlw", "B", "akkk", "hfg", "i", "c", "hyc", true);
    static final HostPlaybackProfile V950 = new HostPlaybackProfile("acoh", "v", "v", "hff", "ej", "c", "iR",
            "hlr", "N", "aknd", "hex", "i", "c", "hxx", true);
}
