package com.ingest.service.outreach;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ingest.service.outreach.PriorityRanker.Candidate;
import com.ingest.service.outreach.PriorityRanker.Criterion;
import com.ingest.service.outreach.PriorityRanker.Settings;

class PriorityScoreTest {

	private static final LocalDate AS_OF = LocalDate.parse("2026-12-17");

	private static final DeadlineBoost BOOST = new DeadlineBoost(true, new BigDecimal("1.5"), 30);

	@Test
	void sortingByBaseScoreReproducesTheExistingRankerOrderExactly() {
		Random random = new Random(20261221);
		var t = Criterion.RISK_TIER;
		var g = Criterion.OPEN_GAPS;
		var s = Criterion.STALENESS;
		for (var order : List.of(List.of(t, g, s), List.of(t, s, g), List.of(g, t, s), List.of(g, s, t),
				List.of(s, t, g), List.of(s, g, t))) {
			for (boolean higherFirst : new boolean[] { true, false }) {
				var settings = new Settings(order, higherFirst);
				List<Candidate> list = randomCandidates(random);
				var score = new PriorityScore(AS_OF, settings);
				List<Candidate> byScore = new ArrayList<>(list);
				byScore.sort(Comparator.comparing(score::of).reversed()
					.thenComparing(c -> c.goldenId().toString()));
				assertThat(byScore).as("%s higherFirst=%s", order, higherFirst)
					.isEqualTo(new PriorityRanker(AS_OF, settings).rank(list));
			}
		}
	}

	/** Few distinct values, so ties are common: unknown tiers, never, equal and future times. */
	private static List<Candidate> randomCandidates(Random random) {
		OffsetDateTime end = OffsetDateTime.of(2026, 12, 18, 0, 0, 0, 0, ZoneOffset.UTC);
		List<Candidate> list = new ArrayList<>();
		for (int i = 0; i < 400; i++) {
			OffsetDateTime at = switch (random.nextInt(5)) {
				case 0 -> null;
				case 1 -> end.plusHours(random.nextInt(3)); // on or after the cut-off: "future"
				case 2 -> end.minusNanos(1_000_000L * (1 + random.nextInt(3)));
				default -> end.minusDays(random.nextInt(5)).minusMinutes(1 + random.nextInt(3))
					.withOffsetSameInstant(ZoneOffset.ofHours(-6));
			};
			Integer tier = random.nextInt(6) == 0 ? null : random.nextInt(5);
			list.add(new Candidate(new UUID(random.nextLong(), random.nextLong()), true, tier,
					1 + random.nextInt(3), at));
		}
		return list;
	}

	@Test
	void boostAppliesAtExactly30DaysAndNotAt31() {
		assertThat(DeadlineBoost.daysToMeasureYearEnd(LocalDate.parse("2026-12-01"), 2026)).isEqualTo(30);
		assertThat(BOOST.appliesAt(30)).isTrue();
		assertThat(DeadlineBoost.daysToMeasureYearEnd(LocalDate.parse("2026-11-30"), 2026)).isEqualTo(31);
		assertThat(BOOST.appliesAt(31)).isFalse();
		assertThat(BOOST.appliesAt(0)).isTrue();
		assertThat(BOOST.appliesAt(-1)).as("deadline already passed").isFalse();
	}

	@Test
	void boostUsesTheRunDateNotTheSnapshotDate() {
		long november = DeadlineBoost.daysToMeasureYearEnd(LocalDate.parse("2026-11-15"), 2026);
		assertThat(november).isEqualTo(46);
		assertThat(BOOST.appliesAt(november)).isFalse();
		long december = DeadlineBoost.daysToMeasureYearEnd(LocalDate.parse("2026-12-21"), 2026);
		assertThat(december).isEqualTo(10);
		assertThat(BOOST.appliesAt(december)).isTrue();
	}

	@Test
	void boostIsFlatAndOffWhenDisabled() {
		assertThat(BOOST.apply(new BigDecimal("4001.2"), 10)).isEqualByComparingTo("6001.8");
		assertThat(new DeadlineBoost(false, new BigDecimal("1.5"), 30).apply(new BigDecimal("4001.2"), 10))
			.isEqualByComparingTo("4001.2");
	}

	@Test
	void runDateIsTheDateInChicagoAndCanBeOverridden() {
		var config = new OutreachConfig();
		Clock live = config.runClock("");
		assertThat(live.getZone()).hasToString("America/Chicago");
		// 03:00 UTC on 1 December is still 30 November in Chicago.
		var instant = OffsetDateTime.parse("2026-12-01T03:00:00Z").toInstant();
		assertThat(LocalDate.now(Clock.fixed(instant, live.getZone()))).isEqualTo(LocalDate.parse("2026-11-30"));
		assertThat(LocalDate.now(config.runClock("2026-12-21"))).isEqualTo(LocalDate.parse("2026-12-21"));
	}

}
