package com.ingest.service.merge;

import static com.ingest.service.merge.M.claim;
import static com.ingest.service.merge.M.m;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ingest.service.merge.ClaimData.Note;
import com.ingest.service.merge.GoldenRecord.Flag;
import com.ingest.service.merge.GoldenRecord.Gap;

class GoldenRecordBuilderTest {

	private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-00000000000a");

	private final GoldenRecordBuilder builder = new GoldenRecordBuilder(LocalDate.parse("2026-12-17"));

	private GoldenRecord one(List<SourceVersion> versions, List<ClaimData> claims) {
		List<GoldenRecord> built = builder.build(TENANT, versions, claims, List.of());
		assertThat(built).hasSize(1);
		return built.get(0);
	}

	private GoldenRecord one(SourceVersion... versions) {
		return one(List.of(versions), List.of());
	}

	@Test
	void mixedOffsetsAreComparedInUtc() {
		// 10:13 at -05:00 is 15:13Z: later than 15:12Z although "10:13" < "15:12" as text.
		var r = one(m("SYN-T-2").first("Bill").cm("Later").contact("2026-10-29T10:13:00-05:00").v(),
				m("SYN-T-1").first("William").cm("Earlier").contact("2026-10-29T15:12:00Z").v());
		assertThat(r.careManager()).isEqualTo("Later");
		assertThat(r.lastContactAt().toInstant()).isEqualTo(OffsetDateTime.parse("2026-10-29T15:13:00Z").toInstant());
	}

	@Test
	void sameInstantInDifferentOffsetsIsATieWonByLowestMbrId() {
		var r = one(m("SYN-T-2").first("Bill").cm("Engström K.").contact("2026-10-29T10:12:00-05:00").v(),
				m("SYN-T-1").first("William").cm("Alvarez R.").contact("2026-10-29T15:12:00Z").v());
		assertThat(r.careManager()).isEqualTo("Alvarez R.");
		assertThat(r.conflicts()).containsExactly(
				new GoldenRecord.Conflict("care_manager", List.of("Alvarez R.", "Engström K.")));
		assertThat(r.goldenId()).isEqualTo(GoldenIds.of(TENANT, new SourceKey("export", "SYN-T-1")));
		assertThat(r.matchReason()).isEqualTo(MatchReason.NICKNAME);
	}

	@Test
	void callDetailsComeFromTheWinningRecord() {
		var r = one(m("SYN-T-2").first("Bill").phone("(404) 555-0100").contact("2026-10-01T00:00:00Z").v(),
				m("SYN-T-1").first("William").phone("404-555-0100").contact("2026-11-01T00:00:00Z").v());
		assertThat(r.displayName()).isEqualTo("William Lopez");
		assertThat(r.phone()).isEqualTo("404-555-0100");
		assertThat(r.preferredLanguage()).isEqualTo("en");
	}

	@Test
	void nullContactLosesToAnyContact() {
		var r = one(m("SYN-T-1").cm("Never").contact(null).v(), m("SYN-T-2").cm("Contacted").v());
		assertThat(r.careManager()).isEqualTo("Contacted");
	}

	@Test
	void revokedOnAnOlderSnapshotStillWins() {
		var older = m("SYN-T-1").consent(Consent.REVOKED).v("export", "2026-11-01");
		var newer = m("SYN-T-1").consent(Consent.GRANTED).contact("2026-12-01T10:00:00Z").v("export", "2026-12-11");
		var r = one(older, newer);
		assertThat(r.consent()).isEqualTo(Consent.REVOKED);
		assertThat(r.contactable()).isFalse();
		assertThat(r.contactBlockReason()).isEqualTo(GoldenRecord.BLOCK_CONSENT_REVOKED);
	}

	@Test
	void revokedOnTheLosingRecordOfAPersonStillWins() {
		var r = one(m("SYN-T-1").consent(Consent.REVOKED).contact("2026-01-01T00:00:00Z").v(),
				m("SYN-T-2").consent(Consent.GRANTED).contact("2026-12-01T00:00:00Z").v());
		assertThat(r.consent()).isEqualTo(Consent.REVOKED);
		assertThat(r.contactable()).isFalse();
	}

	@Test
	void deceasedOnAnOlderRecordStillWinsAndOutranksRevoked() {
		var older = m("SYN-T-1").deceased("2026-11-30").consent(Consent.REVOKED).v("export", "2026-12-01");
		var newer = m("SYN-T-1").contact("2026-12-05T09:00:00Z").v("export", "2026-12-11");
		var r = one(older, newer);
		assertThat(r.deceasedDate()).isEqualTo(LocalDate.parse("2026-11-30"));
		assertThat(r.contactable()).isFalse();
		assertThat(r.contactBlockReason()).isEqualTo(GoldenRecord.BLOCK_DECEASED);
	}

	@Test
	void unknownConsentIsNotAnOptOut() {
		var r = one(m("SYN-T-1").consent(Consent.UNKNOWN).v());
		assertThat(r.contactable()).isTrue();
		assertThat(r.contactBlockReason()).isNull();
	}

	@Test
	void memberWithZeroGapsHasAnEmptyGapList() {
		var r = one(m("SYN-T-1").gaps().v());
		assertThat(r.gaps()).isEmpty();
		assertThat(r.openGapCount()).isZero();
		assertThat(r.contactable()).isTrue();
	}

	@Test
	void gapsAreTheUnionAcrossAPersonsIds() {
		var r = one(m("SYN-T-1").gaps("GSD").v(), m("SYN-T-2").gaps("EED", "GSD").v());
		assertThat(r.gaps()).extracting(Gap::code).containsExactly("EED", "GSD");
	}

	@Test
	void closesGapClaimOnTheOtherIdClosesTheGap() {
		var r = one(List.of(m("SYN-T-1").first("Peggy").gaps("BCS-E").v(),
				m("SYN-T-2").first("Margaret").gaps("BCS-E").v()),
				List.of(claim("SYN-T-2", "BCS-E", "2026-12-12", Note.CLOSES_GAP)));
		assertThat(r.gaps()).containsExactly(new Gap("BCS-E", Gap.Status.CLOSED, LocalDate.parse("2026-12-12")));
		assertThat(r.openGapCount()).isZero();
	}

	@Test
	void closesGapClaimOnlyClosesTheSameCode() {
		var r = one(List.of(m("SYN-T-1").gaps("EED", "BCS-E").v()),
				List.of(claim("SYN-T-1", "EED", "2026-12-14", Note.CLOSES_GAP)));
		assertThat(r.gaps()).containsExactly(new Gap("BCS-E", Gap.Status.OPEN, null),
				new Gap("EED", Gap.Status.CLOSED, LocalDate.parse("2026-12-14")));
	}

	@Test
	void informationalClaimsLeaveGapsUnchangedEvenForTheSameCode() {
		var r = one(List.of(m("SYN-T-1").gaps("GSD").v()),
				List.of(claim("SYN-T-1", "GSD", "2026-12-01", Note.INFORMATIONAL),
						claim("SYN-T-1", "A1C-LAB", "2026-10-31", Note.INFORMATIONAL)));
		assertThat(r.gaps()).containsExactly(new Gap("GSD", Gap.Status.OPEN, null));
	}

	@Test
	void claimWithAServiceDateAfterTheAsOfDateIsIgnoredAndFlagged() {
		var r = one(List.of(m("SYN-T-1").gaps("GSD").v()),
				List.of(claim("SYN-T-1", "GSD", "2026-12-18", Note.CLOSES_GAP)));
		assertThat(r.gaps()).containsExactly(new Gap("GSD", Gap.Status.OPEN, null));
		assertThat(r.hasFlag(Flag.FUTURE_CLAIM_IGNORED)).isTrue();
	}

	@Test
	void futureContactTimeIsKeptFlaggedAndIgnoredForTheWinner() {
		var r = one(m("SYN-T-1").cm("Future").contact("2026-12-18T06:00:00Z").v(),
				m("SYN-T-2").cm("Past").contact("2026-09-01T00:00:00Z").v());
		assertThat(r.careManager()).isEqualTo("Past");
		assertThat(r.hasFlag(Flag.FUTURE_LAST_CONTACT_AT)).isTrue();
	}

	@Test
	void aSingleRecordWithAFutureContactKeepsItsTimeAsReported() {
		var r = one(m("SYN-T-1").contact("2026-12-19T06:00:00Z").v());
		assertThat(r.lastContactAt()).isEqualTo(OffsetDateTime.parse("2026-12-19T06:00:00Z"));
		assertThat(r.hasFlag(Flag.FUTURE_LAST_CONTACT_AT)).isTrue();
	}

	@Test
	void endOfTheAsOfDayIsNotFuture() {
		var r = one(m("SYN-T-1").contact("2026-12-17T23:59:59Z").v());
		assertThat(r.flags()).isEmpty();
	}

	@Test
	void newestSnapshotWinsForTheSameSourceAndId() {
		var r = one(m("SYN-T-1").cm("Newer").contact("2026-01-01T00:00:00Z").v("export", "2026-12-11"),
				m("SYN-T-1").cm("Older").contact("2026-12-01T00:00:00Z").v("export", "2026-11-01"));
		assertThat(r.careManager()).isEqualTo("Newer");
	}

	@Test
	void sameSnapshotTieGoesToTheNewestContact() {
		var r = one(m("SYN-T-1").cm("A").contact("2026-01-01T00:00:00Z").v(),
				m("SYN-T-1").cm("B").contact("2026-02-01T00:00:00Z").v());
		assertThat(r.careManager()).isEqualTo("B");
	}

	@Test
	void claimForAnIdHeldByTwoPeopleInDifferentSourcesIsNotApplied() {
		var a = m("SYN-T-1").first("Ana").gaps("GSD").v("feed-a", "2026-12-11");
		var b = m("SYN-T-1").first("Rosa").last("Other").gaps("GSD").v("feed-b", "2026-12-11");
		var built = builder.build(TENANT, List.of(a, b),
				List.of(claim("SYN-T-1", "GSD", "2026-12-01", Note.CLOSES_GAP)), List.of());
		assertThat(built).hasSize(2).allSatisfy(g -> {
			assertThat(g.openGapCount()).isEqualTo(1);
			assertThat(g.hasFlag(Flag.AMBIGUOUS_CLAIM)).isTrue();
		});
	}

	@Test
	void reviewPairsAreFlaggedOnBothRecordsWithTheOtherId() {
		var built = builder.build(TENANT, List.of(m("SYN-T-1").first("Ana").v(), m("SYN-T-2").first("Rosa").v()),
				List.of(), List.of());
		assertThat(built).hasSize(2);
		assertThat(built.get(0).flags()).containsExactly(new Flag(Flag.REVIEW_POSSIBLE_DUPLICATE, built.get(1).goldenId()));
		assertThat(built.get(1).flags()).containsExactly(new Flag(Flag.REVIEW_POSSIBLE_DUPLICATE, built.get(0).goldenId()));
	}

	@Test
	void outputDoesNotDependOnInputOrder() {
		List<SourceVersion> versions = new ArrayList<>(List.of(
				m("SYN-T-4").first("Bill").cm("X").contact("2026-10-29T10:12:00-05:00").gaps("EED", "GSD").v(),
				m("SYN-T-3").first("William").cm("Y").contact("2026-10-29T15:12:00Z").gaps("GSD").v(),
				m("SYN-T-3").first("William").consent(Consent.REVOKED).v("export", "2026-11-01"),
				m("SYN-T-9").first("Rosa").contact(null).v(),
				m("SYN-T-7").last("Galvan").birth(1963).v(),
				m("SYN-T-8").last("Galvan").birth(1976).deceased("2026-12-01").v()));
		List<ClaimData> claims = new ArrayList<>(List.of(claim("SYN-T-4", "GSD", "2026-12-13", Note.CLOSES_GAP),
				claim("SYN-T-3", "GSD", "2026-12-10", Note.CLOSES_GAP),
				claim("SYN-T-7", "GSD", "2026-12-01", Note.INFORMATIONAL)));
		var expected = builder.build(TENANT, versions, claims, List.of());
		Random random = new Random(11);
		for (int i = 0; i < 25; i++) {
			Collections.shuffle(versions, random);
			Collections.shuffle(claims, random);
			assertThat(builder.build(TENANT, versions, claims, List.of())).isEqualTo(expected);
		}
	}

}
