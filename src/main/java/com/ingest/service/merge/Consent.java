package com.ingest.service.merge;

import java.util.Locale;
import java.util.Optional;

/** outreach_consent. Only REVOKED blocks contact; UNKNOWN is not an opt-out. */
public enum Consent {

	GRANTED, REVOKED, UNKNOWN;

	public String dbValue() {
		return name().toLowerCase(Locale.ROOT);
	}

	public static Optional<Consent> parse(String value) {
		for (Consent c : values()) {
			if (c.dbValue().equals(value)) {
				return Optional.of(c);
			}
		}
		return Optional.empty();
	}

}
