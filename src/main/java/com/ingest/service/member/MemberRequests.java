package com.ingest.service.member;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/** Request bodies. Identifying data travels here, never in the URL. */
public final class MemberRequests {

	private MemberRequests() {
	}

	/** source is optional; it is needed only when two sources use the same mbr_id. */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Lookup(String mbrId, String source) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Search(String careManager, String cursor, Integer limit) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record SearchPage(java.util.List<MemberView> items, String nextCursor) {
	}

}
