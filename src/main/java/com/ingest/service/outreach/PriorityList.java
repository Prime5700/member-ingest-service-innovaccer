package com.ingest.service.outreach;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.ingest.service.member.MemberView;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * The call list. Each item has what is needed to rank and choose; the phone and source
 * ids come from GET /v1/members/{golden_id}. total counts every eligible member.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PriorityList(LocalDate asOfDate, int total, List<Item> items) {

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Item(int rank, UUID goldenId, String displayName, String preferredLanguage, Integer riskTier,
			List<String> openGaps, String careManager, MemberView.LastContact lastContact, String outreachConsent,
			boolean deceased, boolean contactable, String contactBlockReason, List<String> flags) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Request(String careManager, Integer limit) {
	}

}
