package com.ingest.service.outreach;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Orders the outreach call list. Plain Java: no Spring, no SQL.
 * <p>
 * Only contactable members with at least one open gap are listed. They are then sorted
 * by the configured criteria, in the configured order, and finally by golden_id so the
 * order is total and repeatable. The default order (SPEC "Priority order"):
 * <ol>
 * <li>RISK_TIER: highest risk first (tier 4 is highest by default; configurable).</li>
 * <li>OPEN_GAPS: most open gaps first.</li>
 * <li>STALENESS: never contacted first, then the oldest contact first. A contact time after
 * the as-of date is unreliable: it ranks after every real contact time.</li>
 * </ol>
 * A new criterion (such as a deadline) is a new enum value plus config, not a rewrite.
 */
public final class PriorityRanker {

	public enum Criterion {

		RISK_TIER, OPEN_GAPS, STALENESS

	}

	/** order: criteria applied in turn. higherTierIsHigherRisk: true means tier 4 ranks first. */
	public record Settings(List<Criterion> order, boolean higherTierIsHigherRisk) {

		public Settings {
			order = List.copyOf(order);
			if (order.isEmpty() || new HashSet<>(order).size() != order.size()) {
				throw new IllegalArgumentException("Priority order must list each criterion at most once");
			}
		}

		public static Settings defaults() {
			return new Settings(List.of(Criterion.RISK_TIER, Criterion.OPEN_GAPS, Criterion.STALENESS), true);
		}

	}

	/** The ranking view of one golden record. */
	public record Candidate(UUID goldenId, boolean contactable, Integer riskTier, int openGaps,
			OffsetDateTime lastContactAt) {
	}

	private final Instant futureFrom;

	private final Comparator<Candidate> order;

	public PriorityRanker(LocalDate asOfDate, Settings settings) {
		this.futureFrom = asOfDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
		Comparator<Candidate> c = null;
		for (Criterion criterion : settings.order()) {
			Comparator<Candidate> next = switch (criterion) {
				case RISK_TIER -> riskTier(settings.higherTierIsHigherRisk());
				case OPEN_GAPS -> Comparator.comparingInt(Candidate::openGaps).reversed();
				case STALENESS -> staleness();
			};
			c = c == null ? next : c.thenComparing(next);
		}
		this.order = Objects.requireNonNull(c).thenComparing(cand -> cand.goldenId().toString());
	}

	/** The call list: eligible candidates only, best first. */
	public List<Candidate> rank(Collection<Candidate> candidates) {
		List<Candidate> eligible = new ArrayList<>();
		for (Candidate c : candidates) {
			if (c.contactable() && c.openGaps() > 0) {
				eligible.add(c);
			}
		}
		eligible.sort(order);
		return List.copyOf(eligible);
	}

	/** Unknown tier ranks after every known tier. */
	private static Comparator<Candidate> riskTier(boolean higherFirst) {
		Comparator<Integer> tiers = higherFirst ? Comparator.reverseOrder() : Comparator.naturalOrder();
		return Comparator.comparing(Candidate::riskTier, Comparator.nullsLast(tiers));
	}

	/** Never contacted, then oldest contact first, then contact times after the as-of date. */
	private Comparator<Candidate> staleness() {
		return Comparator.comparingInt(this::stalenessBucket)
			.thenComparing(c -> c.lastContactAt() == null ? Instant.MIN : c.lastContactAt().toInstant());
	}

	private int stalenessBucket(Candidate c) {
		if (c.lastContactAt() == null) {
			return 0;
		}
		return c.lastContactAt().toInstant().isBefore(futureFrom) ? 1 : 2;
	}

}
