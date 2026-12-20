package com.ingest.service.merge;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

/** SQL for rebuilding golden records. Every statement is scoped to one tenant. */
@Repository
public class MergeRepository {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	private final NamedParameterJdbcTemplate named;

	public MergeRepository(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
		this.jdbc = jdbc;
		this.named = named;
	}

	/** A stored version plus the bookkeeping the rebuild needs. */
	public record StoredVersion(SourceVersion version, String blockKey, UUID goldenId) {
	}

	/** Serialises all ingest and rebuild work for one tenant until the transaction ends. */
	public void lockTenant(UUID tenantId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:t AS text), 0))")
			.param("t", tenantId)
			.query()
			.listOfRows();
	}

	/** Every version whose mbr_id, block or current golden record is in the given sets. */
	public List<StoredVersion> loadVersions(UUID tenantId, Set<String> mbrIds, Set<String> blockKeys,
			Set<UUID> goldenIds) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("t", tenantId);
		if (!mbrIds.isEmpty()) {
			conditions.add("mbr_id IN (:ids)");
			params.put("ids", mbrIds);
		}
		if (!blockKeys.isEmpty()) {
			conditions.add("block_key IN (:blocks)");
			params.put("blocks", blockKeys);
		}
		if (!goldenIds.isEmpty()) {
			conditions.add("golden_id IN (:goldens)");
			params.put("goldens", goldenIds);
		}
		if (conditions.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT source, mbr_id, content_hash, snapshot_date, payload::text AS payload, block_key, golden_id
				FROM source_records
				WHERE tenant_id = :t AND (%s)
				""".formatted(String.join(" OR ", conditions)))
			.params(params)
			.query((rs, n) -> {
				var parsed = MemberRecordParser.parse(JSON.readTree(rs.getString("payload")));
				if (parsed.rejected()) {
					// Stored payloads passed validation on the way in. No values in the message.
					throw new IllegalStateException("Stored source record no longer parses: " + parsed.rejectReason());
				}
				var key = new SourceKey(rs.getString("source"), rs.getString("mbr_id"));
				var version = new SourceVersion(key, rs.getString("content_hash"),
						rs.getObject("snapshot_date", LocalDate.class), parsed.value());
				return new StoredVersion(version, rs.getString("block_key"), rs.getObject("golden_id", UUID.class));
			})
			.list();
	}

	public List<String> allMbrIds(UUID tenantId) {
		return jdbc.sql("SELECT DISTINCT mbr_id FROM source_records WHERE tenant_id = :t")
			.param("t", tenantId)
			.query(String.class)
			.list();
	}

	/** Tenants that have golden records written by an older GoldenRecordBuilder. */
	public List<UUID> tenantsWithStaleGoldens(int currentVersion) {
		return jdbc.sql("SELECT DISTINCT tenant_id FROM golden_members WHERE builder_version < :v")
			.param("v", currentVersion)
			.query(UUID.class)
			.list();
	}

	/** Active overrides that mention any of the given mbr_ids. */
	public List<MergeOverride> loadOverrides(UUID tenantId, Set<String> mbrIds) {
		if (mbrIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT action, source_a, mbr_id_a, source_b, mbr_id_b FROM merge_overrides
				WHERE tenant_id = :t AND revoked_at IS NULL AND (mbr_id_a IN (:ids) OR mbr_id_b IN (:ids))
				""")
			.param("t", tenantId)
			.param("ids", mbrIds)
			.query((rs, n) -> new MergeOverride(
					MergeOverride.Action.valueOf(rs.getString("action").toUpperCase(java.util.Locale.ROOT)),
					new SourceKey(rs.getString("source_a"), rs.getString("mbr_id_a")),
					new SourceKey(rs.getString("source_b"), rs.getString("mbr_id_b"))))
			.list();
	}

	public List<ClaimData> loadClaims(UUID tenantId, Set<String> mbrIds) {
		if (mbrIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT source, mbr_id, code, service_date, received_date, note FROM claims
				WHERE tenant_id = :t AND mbr_id IN (:ids)
				""")
			.param("t", tenantId)
			.param("ids", mbrIds)
			.query((rs, n) -> new ClaimData(rs.getString("source"), rs.getString("mbr_id"), rs.getString("code"),
					rs.getObject("service_date", LocalDate.class), rs.getObject("received_date", LocalDate.class),
					ClaimData.Note.parse(rs.getString("note")).orElseThrow()))
			.list();
	}

	/** Deletes the old golden records of this set and writes the rebuilt ones. */
	public void replaceGoldens(UUID tenantId, Collection<UUID> oldGoldenIds, List<GoldenRecord> records) {
		if (!oldGoldenIds.isEmpty()) {
			jdbc.sql("DELETE FROM golden_members WHERE tenant_id = :t AND golden_id IN (:ids)")
				.param("t", tenantId)
				.param("ids", oldGoldenIds)
				.update();
		}
		List<MapSqlParameterSource> goldenRows = new ArrayList<>();
		List<MapSqlParameterSource> links = new ArrayList<>();
		for (GoldenRecord g : records) {
			goldenRows.add(new MapSqlParameterSource()
				.addValue("id", g.goldenId())
				.addValue("t", tenantId)
				.addValue("first", g.firstNameKey())
				.addValue("last", g.lastNameKey())
				.addValue("birth", g.birthYear())
				.addValue("phone", g.phoneKey())
				.addValue("name", g.displayName())
				.addValue("callPhone", g.phone())
				.addValue("lang", g.preferredLanguage())
				.addValue("version", GoldenRecordBuilder.VERSION)
				.addValue("cm", g.careManager())
				.addValue("cmKey", MatchKeys.careManager(g.careManager()))
				.addValue("tier", g.riskTier())
				.addValue("gaps", JSON.writeValueAsString(gapsJson(g)))
				.addValue("contactAt", g.lastContactAt(), java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
				.addValue("outcome", g.lastContactOutcome())
				.addValue("consent", g.consent().dbValue())
				.addValue("deceased", g.deceasedDate())
				.addValue("contactable", g.contactable())
				.addValue("block", g.contactBlockReason())
				.addValue("flags", JSON.writeValueAsString(flagsJson(g)))
				.addValue("conflicts", JSON.writeValueAsString(conflictsJson(g))));
			for (SourceKey k : g.members()) {
				links.add(new MapSqlParameterSource()
					.addValue("t", tenantId)
					.addValue("s", k.source())
					.addValue("m", k.mbrId())
					.addValue("g", g.goldenId())
					.addValue("r", g.matchReason().dbValue()));
			}
		}
		named.batchUpdate("""
				INSERT INTO golden_members (golden_id, tenant_id, first_name_key, last_name_key, birth_year,
				    phone_key, care_manager, care_manager_key, risk_tier, gaps, last_contact_at,
				    last_contact_outcome, outreach_consent, deceased_date, contactable, contact_block_reason,
				    flags, conflicts, display_name, phone, preferred_language, builder_version, rebuilt_at)
				VALUES (:id, :t, :first, :last, :birth, :phone, :cm, :cmKey, :tier, CAST(:gaps AS jsonb),
				    :contactAt, :outcome, :consent, :deceased, :contactable, :block, CAST(:flags AS jsonb),
				    CAST(:conflicts AS jsonb), :name, :callPhone, :lang, :version, now())
				""", goldenRows.toArray(MapSqlParameterSource[]::new));
		named.batchUpdate("""
				UPDATE source_records SET golden_id = :g, match_reason = :r
				WHERE tenant_id = :t AND source = :s AND mbr_id = :m
				""", links.toArray(MapSqlParameterSource[]::new));
	}

	private static List<Map<String, Object>> gapsJson(GoldenRecord g) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (GoldenRecord.Gap gap : g.gaps()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("code", gap.code());
			m.put("status", gap.status().name().toLowerCase(java.util.Locale.ROOT));
			m.put("closed_by_service_date",
					gap.closedByServiceDate() == null ? null : gap.closedByServiceDate().toString());
			out.add(m);
		}
		return out;
	}

	private static List<Map<String, Object>> flagsJson(GoldenRecord g) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (GoldenRecord.Flag f : g.flags()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("code", f.code());
			if (f.otherGoldenId() != null) {
				m.put("other_golden_id", f.otherGoldenId().toString());
			}
			out.add(m);
		}
		return out;
	}

	private static List<Map<String, Object>> conflictsJson(GoldenRecord g) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (GoldenRecord.Conflict c : g.conflicts()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("field", c.field());
			m.put("values", c.values());
			out.add(m);
		}
		return out;
	}

}
