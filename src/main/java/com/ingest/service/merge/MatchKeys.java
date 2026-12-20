package com.ingest.service.merge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normalisation used for matching and search. Plain functions, no state. */
public final class MatchKeys {

	private static final Pattern MARKS = Pattern.compile("\\p{M}+");

	private static final Pattern NON_LETTERS = Pattern.compile("[^a-z]");

	private static final Pattern NON_DIGITS = Pattern.compile("\\D");

	private static final Pattern SPACES = Pattern.compile("\\s+");

	private MatchKeys() {
	}

	/** Lower case ASCII letters only: accents, spaces, hyphens and apostrophes are dropped. */
	public static String name(String raw) {
		if (raw == null) {
			return "";
		}
		String folded = MARKS.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKD)).replaceAll("");
		return NON_LETTERS.matcher(folded.toLowerCase(Locale.ROOT)).replaceAll("");
	}

	/** Normalised first name mapped through the nickname table. */
	public static String firstName(String raw) {
		return Nicknames.canonical(name(raw));
	}

	/** Digits only, with a leading US country code 1 removed from 11-digit numbers. */
	public static String phone(String raw) {
		if (raw == null) {
			return "";
		}
		String digits = NON_DIGITS.matcher(raw).replaceAll("");
		return digits.length() == 11 && digits.charAt(0) == '1' ? digits.substring(1) : digits;
	}

	public static boolean isValidPhone(String raw) {
		return phone(raw).length() == 10;
	}

	/** Care manager key for search: accents folded, lower case, single spaces. */
	public static String careManager(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String folded = MARKS.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKD)).replaceAll("");
		return SPACES.matcher(folded.toLowerCase(Locale.ROOT).trim()).replaceAll(" ");
	}

	/**
	 * Hash of normalised last name, birth year and phone. All three must agree for an
	 * auto-merge, so records in different blocks never auto-merge.
	 */
	public static String blockKey(MemberData m) {
		return sha256Hex(name(m.lastName()) + "|" + m.birthYear() + "|" + phone(m.phone()));
	}

	public static String sha256Hex(String value) {
		return sha256Hex(value.getBytes(StandardCharsets.UTF_8));
	}

	public static String sha256Hex(byte[] value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 not available", ex);
		}
	}

}
