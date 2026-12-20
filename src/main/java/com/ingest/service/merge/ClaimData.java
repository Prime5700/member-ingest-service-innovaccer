package com.ingest.service.merge;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;

/** One claim. It applies to member records with the same mbr_id in any member source. */
public record ClaimData(String source, String mbrId, String code, LocalDate serviceDate, LocalDate receivedDate,
		Note note) {

	public enum Note {

		CLOSES_GAP, INFORMATIONAL;

		public String dbValue() {
			return name().toLowerCase(Locale.ROOT);
		}

		public static Optional<Note> parse(String value) {
			for (Note n : values()) {
				if (n.dbValue().equals(value)) {
					return Optional.of(n);
				}
			}
			return Optional.empty();
		}

	}

}
