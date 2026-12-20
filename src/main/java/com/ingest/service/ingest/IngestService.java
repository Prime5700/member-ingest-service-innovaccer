package com.ingest.service.ingest;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ingest.service.error.ApiProblemException;
import com.ingest.service.logging.LogContext;
import com.ingest.service.merge.CanonicalJson;
import com.ingest.service.merge.ClaimRecordParser;
import com.ingest.service.merge.GoldenRebuildService;
import com.ingest.service.merge.MatchKeys;
import com.ingest.service.merge.MemberRecordParser;
import com.ingest.service.merge.MergeRepository;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One ingest request = one transaction holding pg_advisory_xact_lock for the tenant:
 * store source records (or claims), then rebuild the affected golden records from
 * scratch. Either all of it commits or none of it does; a failure is then recorded as a
 * failed run in a separate transaction.
 * <p>
 * Logs carry run id, kind, source and counts only: never names, phones or member ids.
 */
@Service
public class IngestService {

	private static final Logger log = LoggerFactory.getLogger(IngestService.class);

	/** Source names are chosen by the caller and appear in logs, so keep them boring. */
	private static final Pattern SOURCE = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final IngestRepository ingest;

	private final MergeRepository merge;

	private final GoldenRebuildService rebuilder;

	private final TransactionTemplate tx;

	public IngestService(IngestRepository ingest, MergeRepository merge, GoldenRebuildService rebuilder,
			TransactionTemplate tx) {
		this.ingest = ingest;
		this.merge = merge;
		this.rebuilder = rebuilder;
		this.tx = tx;
	}

	public IngestResult ingestMembers(UUID tenantId, String source, byte[] body) {
		return run(tenantId, IngestKind.MEMBERS, source, body);
	}

	public IngestResult ingestClaims(UUID tenantId, String source, byte[] body) {
		return run(tenantId, IngestKind.CLAIMS, source, body);
	}

	private IngestResult run(UUID tenantId, IngestKind kind, String source, byte[] body) {
		if (source == null || !SOURCE.matcher(source).matches()) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "invalid_source",
					"Query parameter 'source' is required: 1-64 characters of a-z, 0-9, '_' or '-'.");
		}
		String fileHash = MatchKeys.sha256Hex(body == null ? new byte[0] : body);
		try {
			JsonNode root = parseBody(body);
			JsonNode data = root.get("data");
			LocalDate snapshot = kind == IngestKind.MEMBERS ? snapshotDate(root) : null;
			IngestResult result = tx.execute(status -> kind == IngestKind.MEMBERS
					? members(tenantId, source, fileHash, data, snapshot) : claims(tenantId, source, fileHash, data));
			log.info("Ingest run {} succeeded: kind={} source={} received={} inserted={} unchanged={} merged={} rejected={}",
					result.runId(), kind.dbValue(), source, result.received(), result.inserted(), result.unchanged(),
					result.merged(), result.rejected());
			return result;
		}
		catch (ApiProblemException ex) {
			recordFailure(tenantId, kind, source, fileHash, ex.errorCode());
			throw ex;
		}
		catch (RuntimeException ex) {
			recordFailure(tenantId, kind, source, fileHash, ex.getClass().getSimpleName());
			throw ex;
		}
	}

	private IngestResult members(UUID tenantId, String source, String fileHash, JsonNode data, LocalDate snapshot) {
		merge.lockTenant(tenantId);
		UUID runId = ingest.createRun(tenantId, IngestKind.MEMBERS, source, fileHash);
		MDC.put(LogContext.RUN_ID, runId.toString());
		int inserted = 0;
		int unchanged = 0;
		int rejected = 0;
		Set<String> touchedIds = new HashSet<>();
		Set<String> touchedBlocks = new HashSet<>();
		int index = 0;
		for (JsonNode record : data.values()) {
			var parsed = MemberRecordParser.parse(record);
			if (parsed.rejected()) {
				ingest.insertReject(tenantId, runId, index, parsed.rejectReason());
				rejected++;
			}
			else {
				String canonical = CanonicalJson.of(record);
				String blockKey = MatchKeys.blockKey(parsed.value());
				var upsert = ingest.upsertSourceRecord(tenantId, source, parsed.value().mbrId(),
						MatchKeys.sha256Hex(canonical), canonical, snapshot, blockKey, runId);
				if (upsert == IngestRepository.Upsert.INSERTED) {
					inserted++;
				}
				else {
					unchanged++;
				}
				if (upsert != IngestRepository.Upsert.UNCHANGED) {
					touchedIds.add(parsed.value().mbrId());
					touchedBlocks.add(blockKey);
				}
			}
			index++;
		}
		var outcome = rebuilder.rebuild(tenantId, touchedIds, touchedBlocks);
		var result = new IngestResult(runId, index, inserted, unchanged, outcome.merged(), rejected);
		ingest.finishRun(runId, result);
		return result;
	}

	private IngestResult claims(UUID tenantId, String source, String fileHash, JsonNode data) {
		merge.lockTenant(tenantId);
		UUID runId = ingest.createRun(tenantId, IngestKind.CLAIMS, source, fileHash);
		MDC.put(LogContext.RUN_ID, runId.toString());
		int inserted = 0;
		int unchanged = 0;
		int combined = 0;
		int rejected = 0;
		Set<String> touchedIds = new HashSet<>();
		int index = 0;
		for (JsonNode record : data.values()) {
			var parsed = ClaimRecordParser.parse(source, record);
			if (parsed.rejected()) {
				ingest.insertReject(tenantId, runId, index, parsed.rejectReason());
				rejected++;
			}
			else {
				switch (ingest.upsertClaim(tenantId, parsed.value(), runId)) {
					case INSERTED -> inserted++;
					case UPDATED -> combined++;
					case UNCHANGED -> unchanged++;
				}
				touchedIds.add(parsed.value().mbrId());
			}
			index++;
		}
		// Claims for members not loaded yet stay stored; they apply when the member arrives.
		rebuilder.rebuild(tenantId, touchedIds, Set.of());
		var result = new IngestResult(runId, index, inserted, unchanged, combined, rejected);
		ingest.finishRun(runId, result);
		return result;
	}

	private static JsonNode parseBody(byte[] body) {
		JsonNode root;
		try {
			root = body == null || body.length == 0 ? null : JSON.readTree(body);
		}
		catch (JacksonException ex) {
			root = null;
		}
		if (root == null || !root.isObject() || root.get("data") == null || !root.get("data").isArray()) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "invalid_body",
					"The body must be a JSON object with a 'data' array.");
		}
		return root;
	}

	private static LocalDate snapshotDate(JsonNode root) {
		JsonNode s = root.get("snapshot_date");
		try {
			if (s != null && s.isString()) {
				return LocalDate.parse(s.stringValue());
			}
		}
		catch (DateTimeParseException ex) {
			// fall through to the fixed error
		}
		throw new ApiProblemException(HttpStatus.BAD_REQUEST, "invalid_snapshot_date",
				"A member file needs 'snapshot_date' as YYYY-MM-DD.");
	}

	private void recordFailure(UUID tenantId, IngestKind kind, String source, String fileHash, String errorCode) {
		try {
			UUID runId = tx.execute(s -> ingest.recordFailedRun(tenantId, kind, source, fileHash, errorCode));
			MDC.put(LogContext.RUN_ID, String.valueOf(runId));
			log.warn("Ingest run {} failed: kind={} source={} error={}", runId, kind.dbValue(), source, errorCode);
		}
		catch (RuntimeException ex) {
			log.warn("Could not record a failed ingest run: {}", ex.getClass().getSimpleName());
		}
	}

}
