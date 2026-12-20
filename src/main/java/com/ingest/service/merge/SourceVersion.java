package com.ingest.service.merge;

import java.time.LocalDate;

/** One stored version (content) of a source member, with the newest snapshot it was seen in. */
public record SourceVersion(SourceKey key, String contentHash, LocalDate snapshotDate, MemberData data) {
}
