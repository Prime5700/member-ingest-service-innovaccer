package com.ingest.service.ingest;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.ingest.service.merge.ClaimData;

/** SQL for ingest runs, source records, claims and rejects. Every statement is tenant-scoped. */
@Repository
public class IngestRepository {

	/** What an upsert did. */
	public enum Upsert {

		INSERTED,
		/** Already stored; for source records the snapshot_date may have been raised. */
		UNCHANGED,
		/** Stored state changed without a new row (a raised snapshot, a combined claim). */
		UPDATED

	}

	private final JdbcClient jdbc;

	public IngestRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public UUID createRun(UUID tenantId, IngestKind kind, String source, String fileHash) {
		return jdbc.sql("""
				INSERT INTO ingest_runs (tenant_id, kind, source, file_hash, status)
				VALUES (:t, :kind, :source, :hash, 'running')
				RETURNING id
				""")
			.param("t", tenantId)
			.param("kind", kind.dbValue())
			.param("source", source)
			.param("hash", fileHash)
			.query(UUID.class)
			.single();
	}

	public void finishRun(UUID runId, IngestResult r) {
		jdbc.sql("""
				UPDATE ingest_runs SET status = 'succeeded', received = :received, inserted = :inserted,
				    unchanged = :unchanged, merged = :merged, rejected = :rejected, finished_at = now()
				WHERE id = :id
				""")
			.param("id", runId)
			.param("received", r.received())
			.param("inserted", r.inserted())
			.param("unchanged", r.unchanged())
			.param("merged", r.merged())
			.param("rejected", r.rejected())
			.update();
	}

	/** Called in its own transaction after the ingest transaction rolled back. */
	public UUID recordFailedRun(UUID tenantId, IngestKind kind, String source, String fileHash, String errorCode) {
		return jdbc.sql("""
				INSERT INTO ingest_runs (tenant_id, kind, source, file_hash, status, error_code, finished_at)
				VALUES (:t, :kind, :source, :hash, 'failed', :code, now())
				RETURNING id
				""")
			.param("t", tenantId)
			.param("kind", kind.dbValue())
			.param("source", source)
			.param("hash", fileHash)
			.param("code", errorCode)
			.query(UUID.class)
			.single();
	}

	public void insertReject(UUID tenantId, UUID runId, int recordIndex, String reason) {
		jdbc.sql("INSERT INTO rejects (tenant_id, run_id, record_index, reason) VALUES (:t, :run, :i, :reason)")
			.param("t", tenantId)
			.param("run", runId)
			.param("i", recordIndex)
			.param("reason", reason)
			.update();
	}

	/**
	 * Payloads are never overwritten: identical content seen again only raises
	 * snapshot_date, and only upwards, so replays and out-of-order loads agree.
	 */
	public Upsert upsertSourceRecord(UUID tenantId, String source, String mbrId, String contentHash,
			String canonicalPayload, LocalDate snapshotDate, String blockKey, UUID runId) {
		return jdbc.sql("""
				INSERT INTO source_records (tenant_id, source, mbr_id, content_hash, payload, snapshot_date,
				    block_key, first_run_id)
				VALUES (:t, :source, :mbr, :hash, CAST(:payload AS jsonb), :snapshot, :block, :run)
				ON CONFLICT (tenant_id, source, mbr_id, content_hash)
				DO UPDATE SET snapshot_date = EXCLUDED.snapshot_date
				WHERE source_records.snapshot_date < EXCLUDED.snapshot_date
				RETURNING (xmax = 0) AS inserted
				""")
			.param("t", tenantId)
			.param("source", source)
			.param("mbr", mbrId)
			.param("hash", contentHash)
			.param("payload", canonicalPayload)
			.param("snapshot", snapshotDate)
			.param("block", blockKey)
			.param("run", runId)
			.query(Boolean.class)
			.optional()
			.map(inserted -> inserted ? Upsert.INSERTED : Upsert.UPDATED)
			.orElse(Upsert.UNCHANGED);
	}

	/**
	 * A claim with the same (source, mbr_id, code, service_date) is combined, never replaced:
	 * closes_gap wins over informational and the earliest received_date is kept. Both are
	 * order-independent, so any load order gives the same stored claim.
	 */
	public Upsert upsertClaim(UUID tenantId, ClaimData c, UUID runId) {
		return jdbc.sql("""
				INSERT INTO claims (tenant_id, source, mbr_id, code, service_date, received_date, note, first_run_id)
				VALUES (:t, :source, :mbr, :code, :service, :received, :note, :run)
				ON CONFLICT (tenant_id, source, mbr_id, code, service_date)
				DO UPDATE SET
				    note = CASE WHEN EXCLUDED.note = 'closes_gap' THEN 'closes_gap' ELSE claims.note END,
				    received_date = LEAST(claims.received_date, EXCLUDED.received_date)
				WHERE (EXCLUDED.note = 'closes_gap' AND claims.note <> 'closes_gap')
				   OR (EXCLUDED.received_date IS NOT NULL
				       AND (claims.received_date IS NULL OR EXCLUDED.received_date < claims.received_date))
				RETURNING (xmax = 0) AS inserted
				""")
			.param("t", tenantId)
			.param("source", c.source())
			.param("mbr", c.mbrId())
			.param("code", c.code())
			.param("service", c.serviceDate())
			.param("received", c.receivedDate())
			.param("note", c.note().dbValue())
			.param("run", runId)
			.query(Boolean.class)
			.optional()
			.map(inserted -> inserted ? Upsert.INSERTED : Upsert.UPDATED)
			.orElse(Upsert.UNCHANGED);
	}

}
