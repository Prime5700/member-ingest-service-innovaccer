package com.ingest.service.merge;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** One person, built from all of their source records and claims. Never patched. */
public record GoldenRecord(UUID goldenId, List<SourceKey> members, MatchReason matchReason, String firstNameKey,
		String lastNameKey, int birthYear, String phoneKey, String displayName, String phone,
		String preferredLanguage, String careManager, Integer riskTier, List<Gap> gaps,
		OffsetDateTime lastContactAt, String lastContactOutcome, Consent consent, LocalDate deceasedDate,
		boolean contactable, String contactBlockReason, List<Flag> flags, List<Conflict> conflicts) {

	public static final String BLOCK_DECEASED = "deceased";

	public static final String BLOCK_CONSENT_REVOKED = "consent_revoked";

	public long openGapCount() {
		return gaps.stream().filter(g -> g.status() == Gap.Status.OPEN).count();
	}

	public boolean hasFlag(String code) {
		return flags.stream().anyMatch(f -> f.code().equals(code));
	}

	/** A care gap. closedByServiceDate is set when a closes_gap claim closed it. */
	public record Gap(String code, Status status, LocalDate closedByServiceDate) {

		public enum Status {

			OPEN, CLOSED

		}

	}

	/** Something a reviewer should see. otherGoldenId is set for review pairs. No PHI. */
	public record Flag(String code, UUID otherGoldenId) {

		/** A last_contact_at after the as-of date: kept, but ignored for winner and ranking. */
		public static final String FUTURE_LAST_CONTACT_AT = "future_last_contact_at";

		/** A deceased_date after the as-of date. Still blocks contact. */
		public static final String FUTURE_DECEASED_DATE = "future_deceased_date";

		/** A closes_gap claim with a service date after the as-of date: not applied. */
		public static final String FUTURE_CLAIM_IGNORED = "future_claim_ignored";

		/** A claim's mbr_id belongs to more than one golden record: not applied. */
		public static final String AMBIGUOUS_CLAIM = "ambiguous_claim";

		/** Same last name, birth year and phone with an unrelated first name: not merged. */
		public static final String REVIEW_POSSIBLE_DUPLICATE = "review_possible_duplicate";

	}

	/** Source records of one person disagree on a served field. values are sorted. */
	public record Conflict(String field, List<String> values) {
	}

}
