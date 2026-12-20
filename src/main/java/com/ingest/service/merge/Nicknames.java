package com.ingest.service.merge;

import java.util.Map;

/**
 * Known nickname equivalents, deliberately small and reviewable. Keys and values are
 * normalised first names (see {@link MatchKeys#name}). Adding an entry can merge
 * people, so every addition needs a reviewer.
 */
public final class Nicknames {

	private static final Map<String, String> CANONICAL = Map.of(
			"bill", "william",
			"peggy", "margaret",
			"alex", "alejandro");

	private Nicknames() {
	}

	/** The canonical form of a normalised first name; the name itself if it has none. */
	public static String canonical(String normalisedFirstName) {
		return CANONICAL.getOrDefault(normalisedFirstName, normalisedFirstName);
	}

}
