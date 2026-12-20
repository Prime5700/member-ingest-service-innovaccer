package com.ingest.service.admin;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only queries for the status page. Each list is capped so the page stays cheap. */
@Repository
public class StatusRepository {

	static final int MAX_RUNS = 50;

	static final int MAX_ROWS = 200;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	public StatusRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public StatusReport.Totals totals(UUID tenantId) {
		return jdbc.sql("""
				SELECT
				  (SELECT count(*) FROM source_records WHERE tenant_id = :t) AS source_records,
				  (SELECT count(*) FROM golden_members WHERE tenant_id = :t) AS golden_records,
				  (SELECT count(*) FROM claims WHERE tenant_id = :t) AS claims,
				  (SELECT count(*) FROM claims c WHERE c.tenant_id = :t AND NOT EXISTS
				      (SELECT 1 FROM source_records s WHERE s.tenant_id = c.tenant_id AND s.mbr_id = c.mbr_id))
				      AS claims_waiting,
				  (SELECT count(*) FROM golden_members WHERE tenant_id = :t
				      AND contact_block_reason = 'consent_revoked') AS revoked,
				  (SELECT count(*) FROM golden_members WHERE tenant_id = :t
				      AND contact_block_reason = 'deceased') AS deceased,
				  (SELECT count(*) FROM golden_members WHERE tenant_id = :t AND contactable
				      AND EXISTS (SELECT 1 FROM jsonb_array_elements(gaps) e WHERE e->>'status' = 'open'))
				      AS priority_list
				""")
			.param("t", tenantId)
			.query((rs, n) -> new StatusReport.Totals(rs.getLong("source_records"), rs.getLong("golden_records"),
					rs.getLong("claims"), rs.getLong("claims_waiting"), rs.getLong("revoked"), rs.getLong("deceased"),
					rs.getLong("priority_list")))
			.single();
	}

	public List<StatusReport.Run> runs(UUID tenantId) {
		return jdbc.sql("""
				SELECT id, kind, source, status, received, inserted, unchanged, merged, rejected, error_code,
				       started_at, finished_at
				FROM ingest_runs WHERE tenant_id = :t ORDER BY started_at DESC, id LIMIT :n
				""")
			.param("t", tenantId)
			.param("n", MAX_RUNS)
			.query((rs, n) -> new StatusReport.Run(rs.getObject("id", UUID.class), rs.getString("kind"),
					rs.getString("source"), rs.getString("status"), rs.getInt("received"), rs.getInt("inserted"),
					rs.getInt("unchanged"), rs.getInt("merged"), rs.getInt("rejected"), rs.getString("error_code"),
					rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class)))
			.list();
	}

	/** Rejects of the runs shown on the page. */
	public List<StatusReport.Reject> rejects(UUID tenantId, List<UUID> runIds) {
		if (runIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT run_id, record_index, reason FROM rejects
				WHERE tenant_id = :t AND run_id IN (:runs) ORDER BY run_id, record_index LIMIT :n
				""")
			.param("t", tenantId)
			.param("runs", runIds)
			.param("n", MAX_ROWS)
			.query((rs, n) -> new StatusReport.Reject(rs.getObject("run_id", UUID.class), rs.getInt("record_index"),
					rs.getString("reason")))
			.list();
	}

	public List<StatusReport.Conflict> conflicts(UUID tenantId) {
		List<StatusReport.Conflict> out = new ArrayList<>();
		jdbc.sql("""
				SELECT golden_id, conflicts::text AS conflicts FROM golden_members
				WHERE tenant_id = :t AND conflicts <> '[]'::jsonb ORDER BY golden_id LIMIT :n
				""")
			.param("t", tenantId)
			.param("n", MAX_ROWS)
			.query((rs, n) -> {
				UUID id = rs.getObject("golden_id", UUID.class);
				for (JsonNode c : JSON.readTree(rs.getString("conflicts")).values()) {
					List<String> values = new ArrayList<>();
					c.get("values").values().forEach(v -> values.add(v.asString()));
					out.add(new StatusReport.Conflict(id, c.get("field").asString(), List.copyOf(values)));
				}
				return null;
			})
			.list();
		return out;
	}

	public List<StatusReport.Flag> flags(UUID tenantId) {
		List<StatusReport.Flag> out = new ArrayList<>();
		jdbc.sql("""
				SELECT golden_id, flags::text AS flags FROM golden_members
				WHERE tenant_id = :t AND flags <> '[]'::jsonb ORDER BY golden_id LIMIT :n
				""")
			.param("t", tenantId)
			.param("n", MAX_ROWS)
			.query((rs, n) -> {
				UUID id = rs.getObject("golden_id", UUID.class);
				for (JsonNode f : JSON.readTree(rs.getString("flags")).values()) {
					JsonNode other = f.get("other_golden_id");
					out.add(new StatusReport.Flag(id, f.get("code").asString(),
							other == null ? null : UUID.fromString(other.asString())));
				}
				return null;
			})
			.list();
		return out;
	}

	public List<StatusReport.Override> overrides(UUID tenantId) {
		return jdbc.sql("""
				SELECT o.id, o.action, o.created_at,
				  (SELECT s.golden_id FROM source_records s WHERE s.tenant_id = o.tenant_id
				      AND s.source = o.source_a AND s.mbr_id = o.mbr_id_a LIMIT 1) AS golden_a,
				  (SELECT s.golden_id FROM source_records s WHERE s.tenant_id = o.tenant_id
				      AND s.source = o.source_b AND s.mbr_id = o.mbr_id_b LIMIT 1) AS golden_b
				FROM merge_overrides o
				WHERE o.tenant_id = :t AND o.revoked_at IS NULL ORDER BY o.id LIMIT :n
				""")
			.param("t", tenantId)
			.param("n", MAX_ROWS)
			.query((rs, n) -> new StatusReport.Override(rs.getLong("id"), rs.getString("action"),
					rs.getObject("golden_a", UUID.class), rs.getObject("golden_b", UUID.class),
					rs.getObject("created_at", OffsetDateTime.class)))
			.list();
	}

}
