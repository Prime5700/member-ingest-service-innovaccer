package com.ingest.service.member;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * A golden record as served to the outreach agent: what supports the call decision and
 * the call itself. Consent and deceased status are always present.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record MemberView(UUID goldenId, String displayName, String phone, String preferredLanguage,
		boolean contactable, String contactBlockReason, String outreachConsent, boolean deceased,
		LocalDate deceasedDate, Integer riskTier, String careManager, List<String> openGaps, List<GapView> gaps,
		LastContact lastContact, List<String> flags, List<SourceId> sourceIds) {

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record GapView(String code, String status, LocalDate closedByServiceDate) {
	}

	/** at is in UTC. outcome is e.g. reached, voicemail, wrong_number. */
	public record LastContact(OffsetDateTime at, String outcome) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record SourceId(String source, String mbrId) {
	}

}
