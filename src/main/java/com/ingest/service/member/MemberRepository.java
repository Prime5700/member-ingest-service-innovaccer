package com.ingest.service.member;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only SQL for serving golden records. Every query is scoped to one tenant. */
@Repository
public class MemberRepository {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String COLUMNS = """
			golden_id, display_name, phone, preferred_language, contactable, contact_block_reason,
			outreach_consent, deceased_date, risk_tier, care_manager, gaps::text AS gaps, last_contact_at,
			last_contact_outcome, flags::text AS flags
			""";

	private final JdbcClient jdbc;

	public MemberRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<GoldenRow> findById(UUID tenantId, UUID goldenId) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM golden_members WHERE tenant_id = :t AND golden_id = :g")
			.param("t", tenantId)
			.param("g", goldenId)
			.query(MemberRepository::row)
			.optional();
	}

	/** Golden records holding this mbr_id (in one source, or in any source when source is null). */
	public List<UUID> goldenIdsForMbrId(UUID tenantId, String mbrId, String source) {
		return jdbc.sql("""
				SELECT DISTINCT golden_id FROM source_records
				WHERE tenant_id = :t AND mbr_id = :m AND golden_id IS NOT NULL
				  AND (CAST(:s AS text) IS NULL OR source = :s)
				""")
			.param("t", tenantId)
			.param("m", mbrId)
			.param("s", source)
			.query(UUID.class)
			.list();
	}

	/** One page of a care manager's members, in golden_id order, after the given id. */
	public List<GoldenRow> searchByCareManager(UUID tenantId, String careManagerKey, UUID after, int limit) {
		return jdbc.sql("SELECT " + COLUMNS + """
				FROM golden_members
				WHERE tenant_id = :t AND care_manager_key = :cm
				  AND (CAST(:after AS uuid) IS NULL OR golden_id > :after)
				ORDER BY golden_id
				LIMIT :limit
				""")
			.param("t", tenantId)
			.param("cm", careManagerKey)
			.param("after", after)
			.param("limit", limit)
			.query(MemberRepository::row)
			.list();
	}

	/** Contactable members with at least one open gap: the only ones that can be ranked. */
	public List<GoldenRow> priorityCandidates(UUID tenantId, String careManagerKey) {
		return jdbc.sql("SELECT " + COLUMNS + """
				FROM golden_members
				WHERE tenant_id = :t AND contactable
				  AND EXISTS (SELECT 1 FROM jsonb_array_elements(gaps) e WHERE e->>'status' = 'open')
				  AND (CAST(:cm AS text) IS NULL OR care_manager_key = :cm)
				""")
			.param("t", tenantId)
			.param("cm", careManagerKey)
			.query(MemberRepository::row)
			.list();
	}

	/** Source ids per golden record, sorted by mbr_id then source. */
	public Map<UUID, List<MemberView.SourceId>> sourceIds(UUID tenantId, Collection<UUID> goldenIds) {
		Map<UUID, List<MemberView.SourceId>> out = new LinkedHashMap<>();
		if (goldenIds.isEmpty()) {
			return out;
		}
		jdbc.sql("""
				SELECT DISTINCT golden_id, source, mbr_id FROM source_records
				WHERE tenant_id = :t AND golden_id IN (:ids)
				ORDER BY golden_id, mbr_id, source
				""")
			.param("t", tenantId)
			.param("ids", goldenIds)
			.query((rs, n) -> {
				out.computeIfAbsent(rs.getObject("golden_id", UUID.class), k -> new ArrayList<>())
					.add(new MemberView.SourceId(rs.getString("source"), rs.getString("mbr_id")));
				return null;
			})
			.list();
		return out;
	}

	/** The newest snapshot each golden record's source records were seen in. */
	public Map<UUID, LocalDate> newestSnapshots(UUID tenantId, Collection<UUID> goldenIds) {
		Map<UUID, LocalDate> out = new LinkedHashMap<>();
		if (!goldenIds.isEmpty()) {
			jdbc.sql("""
					SELECT golden_id, max(snapshot_date) AS newest FROM source_records
					WHERE tenant_id = :t AND golden_id IN (:ids) GROUP BY golden_id
					""")
				.param("t", tenantId)
				.param("ids", goldenIds)
				.query((rs, n) -> out.put(rs.getObject("golden_id", UUID.class),
						rs.getObject("newest", LocalDate.class)))
				.list();
		}
		return out;
	}

	private static GoldenRow row(ResultSet rs, int n) throws SQLException {
		List<MemberView.GapView> gaps = new ArrayList<>();
		for (JsonNode g : JSON.readTree(rs.getString("gaps")).values()) {
			JsonNode closed = g.get("closed_by_service_date");
			gaps.add(new MemberView.GapView(g.get("code").stringValue(), g.get("status").stringValue(),
					closed == null || closed.isNull() ? null : LocalDate.parse(closed.stringValue())));
		}
		TreeSet<String> flags = new TreeSet<>();
		for (JsonNode f : JSON.readTree(rs.getString("flags")).values()) {
			flags.add(f.get("code").stringValue());
		}
		OffsetDateTime contact = rs.getObject("last_contact_at", OffsetDateTime.class);
		Integer tier = rs.getObject("risk_tier", Integer.class);
		return new GoldenRow(rs.getObject("golden_id", UUID.class), rs.getString("display_name"),
				rs.getString("phone"), rs.getString("preferred_language"), rs.getBoolean("contactable"),
				rs.getString("contact_block_reason"), rs.getString("outreach_consent"),
				rs.getObject("deceased_date", LocalDate.class), tier, rs.getString("care_manager"),
				List.copyOf(gaps), contact == null ? null : contact.withOffsetSameInstant(ZoneOffset.UTC),
				rs.getString("last_contact_outcome"), List.copyOf(flags));
	}

}
