package com.ingest.service.outreach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ingest.service.outreach.PriorityRanker.Candidate;
import com.ingest.service.outreach.PriorityRanker.Criterion;
import com.ingest.service.outreach.PriorityRanker.Settings;

class PriorityRankerTest {

	private static final LocalDate AS_OF = LocalDate.parse("2026-12-17");

	private final PriorityRanker ranker = new PriorityRanker(AS_OF, Settings.defaults());

	private static UUID id(int n) {
		return UUID.fromString("00000000-0000-0000-0000-%012d".formatted(n));
	}

	private static Candidate c(int n, Integer tier, int gaps, String contact) {
		return new Candidate(id(n), true, tier, gaps, contact == null ? null : OffsetDateTime.parse(contact));
	}

	private static List<UUID> ids(List<Candidate> ranked) {
		return ranked.stream().map(Candidate::goldenId).toList();
	}

	@Test
	void onlyContactableMembersWithOpenGapsAreListed() {
		var blocked = new Candidate(id(1), false, 4, 3, null); // revoked or deceased
		var noGaps = c(2, 4, 0, null);
		var unknownConsentButContactable = c(3, 1, 1, null);
		assertThat(ids(ranker.rank(List.of(blocked, noGaps, unknownConsentButContactable)))).containsExactly(id(3));
	}

	@Test
	void riskTierThenOpenGapsThenStalenessThenGoldenId() {
		var list = List.of(
				c(1, 3, 3, null),
				c(2, 4, 1, "2026-12-01T00:00:00Z"),
				c(3, 4, 2, "2026-12-01T00:00:00Z"),
				c(4, 4, 2, "2026-06-01T00:00:00Z"),
				c(5, 4, 2, null),
				c(6, 4, 2, null),
				c(7, null, 3, null));
		assertThat(ids(ranker.rank(list))).containsExactly(id(5), id(6), id(4), id(3), id(2), id(1), id(7));
	}

	@Test
	void stalenessComparesInstantsNotOffsetText() {
		// 10:00-06:00 is 16:00Z, later than 15:00Z: the 15:00Z member has waited longer.
		var list = List.of(c(1, 2, 1, "2026-10-01T10:00:00-06:00"), c(2, 2, 1, "2026-10-01T15:00:00Z"));
		assertThat(ids(ranker.rank(list))).containsExactly(id(2), id(1));
	}

	@Test
	void contactTimesAfterTheAsOfDateRankAfterEveryRealContactTime() {
		var list = List.of(c(1, 2, 1, "2026-12-18T06:00:00Z"), c(2, 2, 1, "2026-12-16T00:00:00Z"),
				c(3, 2, 1, null), c(4, 2, 1, "2026-12-17T23:59:00Z"));
		assertThat(ids(ranker.rank(list))).containsExactly(id(3), id(2), id(4), id(1));
	}

	@Test
	void tierDirectionIsConfigurable() {
		var lowFirst = new PriorityRanker(AS_OF,
				new Settings(List.of(Criterion.RISK_TIER, Criterion.OPEN_GAPS, Criterion.STALENESS), false));
		assertThat(ids(lowFirst.rank(List.of(c(1, 4, 1, null), c(2, 1, 1, null))))).containsExactly(id(2), id(1));
	}

	@Test
	void criterionOrderIsConfigurable() {
		var gapsFirst = new PriorityRanker(AS_OF,
				new Settings(List.of(Criterion.OPEN_GAPS, Criterion.RISK_TIER, Criterion.STALENESS), true));
		assertThat(ids(gapsFirst.rank(List.of(c(1, 4, 1, null), c(2, 1, 3, null))))).containsExactly(id(2), id(1));
	}

	@Test
	void settingsRejectEmptyOrRepeatedCriteria() {
		assertThatThrownBy(() -> new Settings(List.of(), true)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Settings(List.of(Criterion.OPEN_GAPS, Criterion.OPEN_GAPS), true))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void orderDoesNotDependOnInputOrder() {
		List<Candidate> list = new ArrayList<>();
		Random random = new Random(3);
		for (int i = 0; i < 60; i++) {
			list.add(c(i, random.nextInt(4) + 1, random.nextInt(3), random.nextBoolean() ? null
					: "2026-%02d-10T12:00:00Z".formatted(random.nextInt(12) + 1)));
		}
		var expected = ranker.rank(list);
		for (int i = 0; i < 20; i++) {
			Collections.shuffle(list, random);
			assertThat(ranker.rank(list)).isEqualTo(expected);
		}
	}

}
