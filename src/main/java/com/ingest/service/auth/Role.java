package com.ingest.service.auth;

import java.util.Locale;

/** Roles an API key can hold. Stored lowercase in api_keys.role. */
public enum Role {

	INGEST, READER, ADMIN;

	public String dbValue() {
		return name().toLowerCase(Locale.ROOT);
	}

	public String authority() {
		return "ROLE_" + name();
	}

	public static Role fromDb(String value) {
		return valueOf(value.toUpperCase(Locale.ROOT));
	}

}
