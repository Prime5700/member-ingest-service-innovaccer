package com.ingest.service.merge;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Field readers shared by the record parsers. A bad field throws {@link Reject} whose
 * reason is a fixed code plus the field name, never the value, so it carries no PHI.
 */
final class RecordParsing {

	static final int MAX_ID_LENGTH = 64;

	static final int MAX_TEXT_LENGTH = 200;

	private RecordParsing() {
	}

	/** A rejected record. The message is "code:field" and is safe to store and show. */
	static final class Reject extends RuntimeException {

		Reject(String code, String field) {
			super(code + ":" + field, null, false, false);
		}

	}

	static JsonNode field(JsonNode record, String name) {
		JsonNode n = record.get(name);
		return n == null || n.isNull() ? null : n;
	}

	static String requiredText(JsonNode record, String name, int maxLength) {
		String s = optionalText(record, name, maxLength);
		if (s == null || s.isBlank()) {
			throw new Reject("missing_field", name);
		}
		return s;
	}

	static String optionalText(JsonNode record, String name, int maxLength) {
		JsonNode n = field(record, name);
		if (n == null) {
			return null;
		}
		if (!n.isString()) {
			throw new Reject("invalid_field", name);
		}
		String s = n.stringValue().trim();
		if (s.length() > maxLength) {
			throw new Reject("invalid_field", name);
		}
		return s.isEmpty() ? null : s;
	}

	static Integer optionalInt(JsonNode record, String name, int min, int max) {
		JsonNode n = field(record, name);
		if (n == null) {
			return null;
		}
		if (!n.isIntegralNumber() || !n.canConvertToInt() || n.intValue() < min || n.intValue() > max) {
			throw new Reject("invalid_field", name);
		}
		return n.intValue();
	}

	static int requiredInt(JsonNode record, String name, int min, int max) {
		Integer i = optionalInt(record, name, min, max);
		if (i == null) {
			throw new Reject("missing_field", name);
		}
		return i;
	}

	static LocalDate optionalDate(JsonNode record, String name) {
		String s = optionalText(record, name, 10);
		if (s == null) {
			return null;
		}
		try {
			return LocalDate.parse(s);
		}
		catch (DateTimeParseException ex) {
			throw new Reject("invalid_field", name);
		}
	}

	static LocalDate requiredDate(JsonNode record, String name) {
		LocalDate d = optionalDate(record, name);
		if (d == null) {
			throw new Reject("missing_field", name);
		}
		return d;
	}

	/** An ISO-8601 time WITH an offset; a time without one cannot be put on the UTC line. */
	static OffsetDateTime optionalOffsetDateTime(JsonNode record, String name) {
		String s = optionalText(record, name, 40);
		if (s == null) {
			return null;
		}
		try {
			return OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
		}
		catch (DateTimeParseException ex) {
			throw new Reject("invalid_field", name);
		}
	}

	static List<String> stringList(JsonNode record, String name) {
		JsonNode n = field(record, name);
		if (n == null) {
			return List.of();
		}
		if (!n.isArray()) {
			throw new Reject("invalid_field", name);
		}
		List<String> out = new ArrayList<>();
		for (JsonNode item : n.values()) {
			if (!item.isString() || item.stringValue().isBlank() || item.stringValue().length() > MAX_ID_LENGTH) {
				throw new Reject("invalid_field", name);
			}
			out.add(item.stringValue().trim());
		}
		return out;
	}

}
