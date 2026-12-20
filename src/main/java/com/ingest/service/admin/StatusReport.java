package com.ingest.service.admin;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * What the admin status page shows for one tenant. Members appear only by golden_id;
 * rejects only by run and record index. No names, phones or member ids.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record StatusReport(LocalDate asOfDate, OffsetDateTime generatedAt, Totals totals, List<Run> runs,
		List<Reject> rejects, List<Conflict> conflicts, List<Flag> flags, List<Override> overrides) {

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Totals(long sourceRecords, long goldenRecords, long claims, long claimsWaitingForMember,
			long notContactableRevoked, long notContactableDeceased, long priorityList) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Run(UUID runId, String kind, String source, String status, int received, int inserted,
			int unchanged, int merged, int rejected, String errorCode, OffsetDateTime startedAt,
			OffsetDateTime finishedAt) {
	}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Reject(UUID runId, int recordIndex, String reason) {
	}

	/** Source records of one person disagree on a served field (e.g. care_manager). */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Conflict(UUID goldenId, String field, List<String> values) {
	}

	/** Review pairs, future timestamps, ignored or ambiguous claims. */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Flag(UUID goldenId, String code, UUID otherGoldenId) {
	}

	/** An active reviewer correction, shown by the golden records it currently touches. */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Override(long id, String action, UUID goldenIdA, UUID goldenIdB, OffsetDateTime createdAt) {
	}

}
