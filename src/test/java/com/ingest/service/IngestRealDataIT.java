package com.ingest.service;

import static com.ingest.service.IngestTestSupport.ALL_FILES;
import static com.ingest.service.IngestTestSupport.CLAIMS_FILE;
import static com.ingest.service.IngestTestSupport.MEMBER_FILES;
import static com.ingest.service.IngestTestSupport.count;
import static com.ingest.service.IngestTestSupport.dataFile;
import static com.ingest.service.IngestTestSupport.ingest;
import static com.ingest.service.IngestTestSupport.pathFor;
import static com.ingest.service.IngestTestSupport.shuffledRecords;
import static com.ingest.service.IngestTestSupport.state;
import static com.ingest.service.IngestTestSupport.wipe;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.IngestTestSupport.Tenant;
import com.ingest.service.auth.ApiKeyRepository;
import com.ingest.service.merge.GoldenIds;
import com.ingest.service.merge.SourceKey;

import tools.jackson.databind.JsonNode;

/** The "Expected results" of SPEC.md, checked against the real files in data/. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
class IngestRealDataIT {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	Tenant tenant;

	@BeforeEach
	void freshTenant() {
		tenant = IngestTestSupport.newTenant(keys, jdbc);
	}

	/** Loads the files in the given order; returns the responses. */
	private List<JsonNode> load(List<String> files) throws Exception {
		List<JsonNode> responses = new ArrayList<>();
		for (String f : files) {
			responses.add(ingest(port, tenant, pathFor(f), dataFile(f)));
		}
		return responses;
	}

	private UUID goldenOf(String mbrId) {
		return jdbc.sql("SELECT DISTINCT golden_id FROM source_records WHERE tenant_id = :t AND mbr_id = :m")
			.param("t", tenant.id())
			.param("m", mbrId)
			.query(UUID.class)
			.single();
	}

	private String gapsOf(String mbrId) {
		return jdbc.sql("SELECT gaps::text FROM golden_members WHERE tenant_id = :t AND golden_id = :g")
			.param("t", tenant.id())
			.param("g", goldenOf(mbrId))
			.query(String.class)
			.single();
	}

	private long distinctGoldens(String firstName, String lastName) {
		return jdbc.sql("""
				SELECT count(DISTINCT golden_id) FROM source_records
				WHERE tenant_id = :t AND payload->>'first_name' = :f AND payload->>'last_name' = :l
				""").param("t", tenant.id()).param("f", firstName).param("l", lastName).query(Long.class).single();
	}

	@Test
	void expectedResultsFromSpec() throws Exception {
		List<JsonNode> responses = load(ALL_FILES);

		// Per-run counts: every record is new, valid, and the three pairs merge once each.
		int[] sizes = { 25, 25, 25, 25, 15, 8 };
		int mergedTotal = 0;
		for (int i = 0; i < sizes.length; i++) {
			JsonNode r = responses.get(i);
			assertThat(r.get("run_id").asString()).isNotBlank();
			assertThat(r.get("received").asInt()).isEqualTo(sizes[i]);
			assertThat(r.get("inserted").asInt()).isEqualTo(sizes[i]);
			assertThat(r.get("unchanged").asInt()).isZero();
			assertThat(r.get("rejected").asInt()).isZero();
			mergedTotal += r.get("merged").asInt();
		}
		assertThat(mergedTotal).isEqualTo(3);
		assertThat(responses.get(5).get("merged").asInt()).isZero();

		// 115 source records become 112 golden records.
		assertThat(count(jdbc, "SELECT count(*) FROM source_records WHERE tenant_id = :t", tenant.id())).isEqualTo(115);
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(112);

		// The three nickname pairs merge, with reason "nickname"; golden_id = v5(lowest id).
		for (String[] pair : List.of(new String[] { "SYN-M-978123", "SYN-M-922659" },
				new String[] { "SYN-M-972274", "SYN-M-099791" }, new String[] { "SYN-M-250569", "SYN-M-026924" })) {
			assertThat(goldenOf(pair[0])).isEqualTo(goldenOf(pair[1]));
			String lowest = pair[0].compareTo(pair[1]) < 0 ? pair[0] : pair[1];
			assertThat(goldenOf(pair[0])).isEqualTo(GoldenIds.of(tenant.id(), new SourceKey("export", lowest)));
		}
		assertThat(count(jdbc, """
				SELECT count(*) FROM source_records WHERE tenant_id = :t AND match_reason = 'nickname'
				""", tenant.id())).isEqualTo(6);

		// The two Hiroshi Saldanas and the two Hiroshi Galvans stay separate.
		assertThat(distinctGoldens("Hiroshi", "Saldana")).isEqualTo(2);
		assertThat(distinctGoldens("Hiroshi", "Galvan")).isEqualTo(2);

		// SYN-M-250569 shows BCS-E closed, from the claim on SYN-M-026924.
		assertThat(gapsOf("SYN-M-250569")).isEqualTo(gapsOf("SYN-M-026924"))
			.isEqualTo("[{\"code\": \"BCS-E\", \"status\": \"closed\", \"closed_by_service_date\": \"2026-12-12\"}]");
		// SYN-M-623296 keeps EED open (GSD closed). SYN-M-643287 keeps BCS-E open (EED closed).
		assertThat(gapsOf("SYN-M-623296")).contains("{\"code\": \"EED\", \"status\": \"open\"")
			.contains("{\"code\": \"GSD\", \"status\": \"closed\"");
		assertThat(gapsOf("SYN-M-643287")).contains("{\"code\": \"BCS-E\", \"status\": \"open\"")
			.contains("{\"code\": \"EED\", \"status\": \"closed\"");
		// The A1C-LAB claim is informational: SYN-M-464462's gaps stay open.
		assertThat(gapsOf("SYN-M-464462")).contains("\"status\": \"open\"").doesNotContain("\"status\": \"closed\"");

		// 12 members have revoked consent and are not contactable; nobody is deceased.
		assertThat(count(jdbc, """
				SELECT count(*) FROM golden_members WHERE tenant_id = :t AND NOT contactable
				""", tenant.id())).isEqualTo(12);
		assertThat(count(jdbc, """
				SELECT count(*) FROM golden_members
				WHERE tenant_id = :t AND outreach_consent = 'revoked' AND contact_block_reason = 'consent_revoked'
				""", tenant.id())).isEqualTo(12);

		// 2 golden records end with no open gaps (both because of claims).
		String noOpenGaps = """
				NOT EXISTS (SELECT 1 FROM jsonb_array_elements(gaps) e WHERE e->>'status' = 'open')
				""";
		List<UUID> zeroGap = jdbc.sql("SELECT golden_id FROM golden_members WHERE tenant_id = :t AND " + noOpenGaps)
			.param("t", tenant.id()).query(UUID.class).list();
		assertThat(zeroGap).containsExactlyInAnyOrder(goldenOf("SYN-M-090837"), goldenOf("SYN-M-250569"));

		// The priority list will hold 98: 112 - 12 revoked - 2 with no open gaps.
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t AND contactable AND NOT "
				+ noOpenGaps, tenant.id())).isEqualTo(98);

		// Future contact times: kept as reported and flagged.
		for (String[] idAndDate : List.of(new String[] { "SYN-M-744031", "2026-12-18" },
				new String[] { "SYN-M-858695", "2026-12-19" })) {
			String row = jdbc.sql("""
					SELECT flags::text || ' ' || to_char(last_contact_at AT TIME ZONE 'UTC', 'YYYY-MM-DD')
					FROM golden_members WHERE tenant_id = :t AND golden_id = :g
					""").param("t", tenant.id()).param("g", goldenOf(idAndDate[0])).query(String.class).single();
			assertThat(row).contains("future_last_contact_at").endsWith(idAndDate[1]);
		}
		assertThat(count(jdbc, """
				SELECT count(*) FROM golden_members WHERE tenant_id = :t AND flags @> '[{"code":"future_last_contact_at"}]'
				""", tenant.id())).isEqualTo(2);

		// Bill/William tie at the same instant: lowest mbr_id (William) wins; conflict recorded.
		String billWilliam = jdbc.sql("""
				SELECT care_manager || ' ' || conflicts::text FROM golden_members WHERE tenant_id = :t AND golden_id = :g
				""").param("t", tenant.id()).param("g", goldenOf("SYN-M-922659")).query(String.class).single();
		assertThat(billWilliam).startsWith("Alvarez R. ").contains("care_manager").contains("Engström K.");
	}

	@Test
	void replayingEveryFileChangesNothing() throws Exception {
		load(ALL_FILES);
		List<String> before = state(jdbc, tenant.id());

		List<JsonNode> replay = load(ALL_FILES);
		for (JsonNode r : replay) {
			assertThat(r.get("inserted").asInt()).isZero();
			assertThat(r.get("merged").asInt()).isZero();
			assertThat(r.get("rejected").asInt()).isZero();
			assertThat(r.get("unchanged").asInt()).isEqualTo(r.get("received").asInt());
		}
		assertThat(state(jdbc, tenant.id())).isEqualTo(before);
		assertThat(count(jdbc, "SELECT count(*) FROM ingest_runs WHERE tenant_id = :t AND status = 'succeeded'",
				tenant.id())).isEqualTo(12);
	}

	@Test
	void anyFileOrderAndRecordOrderGivesIdenticalResults() throws Exception {
		load(ALL_FILES);
		List<String> baseline = state(jdbc, tenant.id());
		assertThat(baseline).isNotEmpty();

		List<List<String>> orders = new ArrayList<>();
		List<String> claimsFirst = new ArrayList<>(List.of(CLAIMS_FILE));
		claimsFirst.addAll(MEMBER_FILES);
		orders.add(claimsFirst);
		List<String> reversed = new ArrayList<>(ALL_FILES);
		Collections.reverse(reversed);
		orders.add(reversed);
		Random random = new Random(20261217);
		for (int i = 0; i < 4; i++) {
			List<String> shuffled = new ArrayList<>(ALL_FILES);
			Collections.shuffle(shuffled, random);
			orders.add(shuffled);
		}

		for (List<String> order : orders) {
			wipe(jdbc, tenant.id());
			int merged = 0;
			for (String f : order) {
				merged += ingest(port, tenant, pathFor(f), shuffledRecords(dataFile(f), random)).get("merged").asInt();
			}
			assertThat(state(jdbc, tenant.id())).as("order %s", order).isEqualTo(baseline);
			assertThat(merged).as("merged total for order %s", order).isEqualTo(3);
		}
	}

	@Test
	void concurrentIngestsForOneTenantAreSerialisedByTheLock() throws Exception {
		load(ALL_FILES);
		List<String> baseline = state(jdbc, tenant.id());
		wipe(jdbc, tenant.id());

		ExecutorService pool = Executors.newFixedThreadPool(ALL_FILES.size());
		try {
			List<Callable<JsonNode>> calls = new ArrayList<>();
			for (String f : ALL_FILES) {
				calls.add(() -> ingest(port, tenant, pathFor(f), dataFile(f)));
			}
			for (Future<JsonNode> f : pool.invokeAll(calls)) {
				assertThat(f.get().get("rejected").asInt()).isZero();
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(state(jdbc, tenant.id())).isEqualTo(baseline);
	}

}
