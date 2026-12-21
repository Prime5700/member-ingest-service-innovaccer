package com.ingest.service.outreach;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Stage 3 rule: a flat multiplier on the priority score when the run date is within
 * windowDays of the gap's measure-year end (31 December). Not per gap, not tied to tier.
 * Once that date has passed there is no deadline left to chase, so no boost.
 */
public record DeadlineBoost(boolean enabled, BigDecimal multiplier, int windowDays) {

	public static long daysToMeasureYearEnd(LocalDate runDate, int measureYear) {
		return ChronoUnit.DAYS.between(runDate, LocalDate.of(measureYear, 12, 31));
	}

	public boolean appliesAt(long daysToYearEnd) {
		return enabled && daysToYearEnd >= 0 && daysToYearEnd <= windowDays;
	}

	public BigDecimal apply(BigDecimal baseScore, long daysToYearEnd) {
		return appliesAt(daysToYearEnd) ? baseScore.multiply(multiplier) : baseScore;
	}

}
