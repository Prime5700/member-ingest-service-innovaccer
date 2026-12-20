package com.ingest.service.merge;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** One validated member record as a source sent it. */
public record MemberData(String mbrId, String firstName, String lastName, String sex, int birthYear,
		String preferredLanguage, String phone, String careManager, Integer riskTier, List<String> openGaps,
		OffsetDateTime lastContactAt, String lastContactOutcome, Consent consent, LocalDate deceasedDate) {

	public MemberData {
		openGaps = List.copyOf(openGaps);
	}

}
