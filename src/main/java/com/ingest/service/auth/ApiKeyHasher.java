package com.ingest.service.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 of the raw key, hex encoded. Keys are long random strings, so a fast,
 * deterministic hash is enough and lets us look the key up by its hash.
 */
public final class ApiKeyHasher {

	private ApiKeyHasher() {
	}

	public static String hash(String rawKey) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(rawKey.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 not available", ex);
		}
	}

}
