package com.ingest.service.outreach;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import com.ingest.service.outreach.PriorityRanker.Candidate;

/**
 * A numeric form of {@link PriorityRanker}'s order: sorting by score (highest first), then
 * golden_id, gives exactly the ranker's order. Plain Java; the ranker itself is unchanged.
 * <p>
 * Each criterion becomes one digit group, in the configured order, so a lower criterion can
 * never outweigh a higher one. With the default order the score reads as
 * {@code (tier + 1) * 1000 + open gaps + time since contact as a fraction}: 5002.999… is
 * tier 4, two open gaps, never contacted. Contact times count in milliseconds.
 */
public final class PriorityScore {

	private static final long TIERS = 101;

	private static final long GAPS = 1_000;

	private static final long STALENESS = 10_000_000_000_000L; // ms, about 158 years either side of the as-of date

	private final PriorityRanker.Settings settings;

	private final Instant futureFrom;

	public PriorityScore(LocalDate asOfDate, PriorityRanker.Settings settings) {
		this.settings = settings;
		this.futureFrom = asOfDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	public BigDecimal of(Candidate c) {
		long score = 0;
		for (PriorityRanker.Criterion criterion : settings.order()) {
			score = switch (criterion) {
				case RISK_TIER -> score * TIERS + tier(c.riskTier());
				case OPEN_GAPS -> score * GAPS + Math.min(c.openGaps(), GAPS - 1);
				case STALENESS -> score * STALENESS + staleness(c);
			};
		}
		return BigDecimal.valueOf(score, 13);
	}

	/** 0 = unknown tier (ranks last), else 1..100 with the riskiest tier highest. */
	private long tier(Integer tier) {
		if (tier == null) {
			return 0;
		}
		long t = Math.max(0, Math.min(99, tier));
		return settings.higherTierIsHigherRisk() ? t + 1 : 100 - t;
	}

	/**
	 * Never contacted is highest, then the longest wait. Times are measured from the end of
	 * the as-of day, so times after it fall below the midpoint, under every real contact.
	 */
	private long staleness(Candidate c) {
		if (c.lastContactAt() == null) {
			return STALENESS - 1;
		}
		long waited = futureFrom.toEpochMilli() - c.lastContactAt().toInstant().toEpochMilli();
		return Math.max(0, Math.min(STALENESS - 2, STALENESS / 2 + waited));
	}

}
