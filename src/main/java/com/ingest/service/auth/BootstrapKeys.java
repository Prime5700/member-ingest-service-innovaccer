package com.ingest.service.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Parses BOOTSTRAP_KEYS: entries "tenant:role:key" separated by ';'. Error messages
 * name the entry position only, never the key.
 */
public final class BootstrapKeys {

	static final int MIN_KEY_LENGTH = 32;

	private static final Pattern TENANT = Pattern.compile("[a-z0-9][a-z0-9_-]{0,62}");

	public record Entry(String tenant, Role role, String rawKey) {

		@Override
		public String toString() {
			return "Entry[tenant=" + tenant + ", role=" + role + ", rawKey=***]";
		}

	}

	private BootstrapKeys() {
	}

	public static List<Entry> parse(String value) {
		List<Entry> entries = new ArrayList<>();
		if (value == null || value.isBlank()) {
			return entries;
		}
		String[] parts = value.split(";");
		for (int i = 0; i < parts.length; i++) {
			String part = parts[i].trim();
			if (part.isEmpty()) {
				continue;
			}
			String[] fields = part.split(":", 3);
			if (fields.length != 3) {
				throw new IllegalArgumentException("BOOTSTRAP_KEYS entry " + (i + 1) + " is not tenant:role:key");
			}
			String tenant = fields[0].trim().toLowerCase(Locale.ROOT);
			if (!TENANT.matcher(tenant).matches()) {
				throw new IllegalArgumentException("BOOTSTRAP_KEYS entry " + (i + 1) + " has an invalid tenant name");
			}
			Role role;
			try {
				role = Role.fromDb(fields[1].trim());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("BOOTSTRAP_KEYS entry " + (i + 1) + " has an unknown role");
			}
			String key = fields[2].trim();
			if (key.length() < MIN_KEY_LENGTH) {
				throw new IllegalArgumentException(
						"BOOTSTRAP_KEYS entry " + (i + 1) + " key is shorter than " + MIN_KEY_LENGTH + " characters");
			}
			entries.add(new Entry(tenant, role, key));
		}
		return entries;
	}

}
