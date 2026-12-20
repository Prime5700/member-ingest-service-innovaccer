package com.ingest.service.member;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** One golden_members row as read for serving. */
public record GoldenRow(UUID goldenId, String displayName, String phone, String preferredLanguage,
		boolean contactable, String contactBlockReason, String outreachConsent, LocalDate deceasedDate,
		Integer riskTier, String careManager, List<MemberView.GapView> gaps, OffsetDateTime lastContactAt,
		String lastContactOutcome, List<String> flags) {

	public List<String> openGaps() {
		return gaps.stream().filter(g -> "open".equals(g.status())).map(MemberView.GapView::code).toList();
	}

	public MemberView.LastContact lastContact() {
		return new MemberView.LastContact(lastContactAt, lastContactOutcome);
	}

	public MemberView toView(List<MemberView.SourceId> sourceIds) {
		return new MemberView(goldenId, displayName, phone, preferredLanguage, contactable, contactBlockReason,
				outreachConsent, deceasedDate != null, deceasedDate, riskTier, careManager, openGaps(), gaps,
				lastContact(), flags, sourceIds);
	}

}
