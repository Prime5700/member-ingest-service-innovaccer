package com.ingest.service.merge;

import java.util.Comparator;

/** One source's member. mbr_id is unique only within its source. Ordered by mbr_id, then source. */
public record SourceKey(String source, String mbrId) implements Comparable<SourceKey> {

	private static final Comparator<SourceKey> ORDER = Comparator.comparing(SourceKey::mbrId)
		.thenComparing(SourceKey::source);

	@Override
	public int compareTo(SourceKey other) {
		return ORDER.compare(this, other);
	}

}
