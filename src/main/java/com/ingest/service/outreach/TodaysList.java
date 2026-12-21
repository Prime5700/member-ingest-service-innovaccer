package com.ingest.service.outreach;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.ingest.service.member.MemberView;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/** Today's top members per care manager, with how each score was reached. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record TodaysList(LocalDate runDate, boolean boostEnabled, BigDecimal boostMultiplier,
		int deadlineWindowDays, List<Group> careManagers) {

	/** eligible counts every contactable member with an open gap, listed or not. */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Group(String careManager, int eligible, List<Member> members) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Member(int rank, UUID goldenId, String displayName, String preferredLanguage, Integer riskTier,
			List<String> openGaps, MemberView.LastContact lastContact, String outreachConsent, boolean deceased,
			boolean contactable, String contactBlockReason, List<String> flags, int measureYear,
			long daysToMeasureYearEnd, BigDecimal baseScore, boolean boostApplied, BigDecimal finalScore) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Request(String careManager) {
	}

}
