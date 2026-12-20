package com.ingest.service;

import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.post;
import static com.ingest.service.IngestTestSupport.JSON;
import static com.ingest.service.IngestTestSupport.count;
import static com.ingest.service.IngestTestSupport.dataFile;
import static com.ingest.service.IngestTestSupport.fixture;
import static com.ingest.service.IngestTestSupport.ingest;
import static com.ingest.service.IngestTestSupport.state;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.IngestTestSupport.Tenant;
import com.ingest.service.auth.ApiKeyRepository;
import com.ingest.service.merge.GoldenRebuildService;

import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class IngestApiIT {

	private static final String MEMBERS = "/v1/ingest/members?source=fixture";

	private static final String CLAIMS = "/v1/ingest/claims?source=claims";

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	@Autowired
	GoldenRebuildService rebuilder;

	Tenant tenant;

	@BeforeEach
	void freshTenant() {
		tenant = IngestTestSupport.newTenant(keys, jdbc);
	}

	private String golden(String mbrId, String column) {
		return jdbc.sql("""
				SELECT g.%s::text FROM golden_members g
				JOIN source_records s ON s.tenant_id = g.tenant_id AND s.golden_id = g.golden_id
				WHERE g.tenant_id = :t AND s.mbr_id = :m LIMIT 1
				""".formatted(column)).param("t", tenant.id()).param("m", mbrId).query(String.class).single();
	}

	private static byte[] page(String snapshotDate, String... records) {
		return ("{\"snapshot_date\":\"" + snapshotDate + "\",\"data\":[" + String.join(",", records) + "]}")
			.getBytes(StandardCharsets.UTF_8);
	}

	private static String member(String mbrId, String first, String phone, String careManager) {
		return """
				{"mbr_id":"%s","first_name":"%s","last_name":"Fixture","sex":"F","birth_year":1960,
				 "preferred_language":"en","phone":"%s","care_manager":"%s","risk_tier":2,"open_gaps":["GSD"],
				 "last_contact_at":"2026-10-01T10:00:00Z","last_contact_outcome":"reached",
				 "outreach_consent":"granted","deceased_date":null}
				""".formatted(mbrId, first, phone, careManager);
	}

	// --- auth and request validation -------------------------------------------------

	@Test
	void ingestNeedsAnIngestKey() throws Exception {
		byte[] body = fixture("synthetic_members.json");
		assertThat(post(port, MEMBERS, null, body).statusCode()).isEqualTo(401);
		assertThat(post(port, MEMBERS, bearer(TestKeys.A_READER), body).statusCode()).isEqualTo(403);
		assertThat(post(port, CLAIMS, bearer(TestKeys.A_READER), body).statusCode()).isEqualTo(403);
	}

	@Test
	void sourceIsRequiredAndRestricted() throws Exception {
		byte[] body = fixture("synthetic_members.json");
		for (String path : List.of("/v1/ingest/members", "/v1/ingest/members?source=Bad%20Source",
				"/v1/ingest/members?source=SYN-M-916766")) {
			var r = post(port, path, bearer(tenant.ingestKey()), body);
			assertThat(r.statusCode()).as(path).isEqualTo(400);
			assertThat(r.body()).contains("invalid_source").doesNotContain("SYN-M");
		}
	}

	@Test
	void malformedBodyIs400WithFixedTextAndAFailedRun() throws Exception {
		String secretish = "{\"data\": [ {\"first_name\": \"Zelda\", ";
		var r = post(port, MEMBERS, bearer(tenant.ingestKey()), secretish.getBytes(StandardCharsets.UTF_8));
		assertThat(r.statusCode()).isEqualTo(400);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
				ct -> assertThat(ct).startsWith("application/problem+json"));
		assertThat(r.body()).contains("invalid_body").doesNotContain("Zelda");

		var noSnapshot = post(port, MEMBERS, bearer(tenant.ingestKey()), "{\"data\":[]}".getBytes());
		assertThat(noSnapshot.statusCode()).isEqualTo(400);
		assertThat(noSnapshot.body()).contains("invalid_snapshot_date");

		assertThat(jdbc.sql("SELECT error_code FROM ingest_runs WHERE tenant_id = :t AND status = 'failed'")
			.param("t", tenant.id()).query(String.class).list())
			.containsExactlyInAnyOrder("invalid_body", "invalid_snapshot_date");
	}

	@Test
	void invalidRecordsAreRejectedWithPhiFreeReasons() throws Exception {
		String good = member("SYN-FX-100001", "Valid", "(555) 010-1001", "Fixture C.");
		String noFirst = member("SYN-FX-100002", "", "(555) 010-1002", "Fixture C.");
		String badPhone = member("SYN-FX-100003", "Short", "010-1003", "Fixture C.");
		String badConsent = member("SYN-FX-100004", "Maybe", "(555) 010-1004", "Fixture C.")
			.replace("\"granted\"", "\"maybe\"");
		String noOffset = member("SYN-FX-100005", "Local", "(555) 010-1005", "Fixture C.")
			.replace("2026-10-01T10:00:00Z", "2026-10-01T10:00:00");
		var body = page("2026-12-11", good, noFirst, badPhone, badConsent, noOffset);

		var r = post(port, MEMBERS, bearer(tenant.ingestKey()), body);
		assertThat(r.statusCode()).isEqualTo(200);
		JsonNode result = JSON.readTree(r.body());
		assertThat(result.get("received").asInt()).isEqualTo(5);
		assertThat(result.get("inserted").asInt()).isEqualTo(1);
		assertThat(result.get("rejected").asInt()).isEqualTo(4);
		assertThat(r.body()).doesNotContain("SYN-FX").doesNotContain("010-100");

		List<String> reasons = jdbc.sql("""
				SELECT record_index || ' ' || reason FROM rejects WHERE tenant_id = :t ORDER BY record_index
				""").param("t", tenant.id()).query(String.class).list();
		assertThat(reasons).containsExactly("1 missing_field:first_name", "2 invalid_field:phone",
				"3 invalid_field:outreach_consent", "4 invalid_field:last_contact_at");
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(1);
	}

	// --- synthetic fixtures -----------------------------------------------------------

	@Test
	void deceasedMemberIsNeverContactable() throws Exception {
		ingest(port, tenant, MEMBERS, fixture("synthetic_members.json"));
		assertThat(golden("SYN-FX-000001", "contactable")).isEqualTo("false");
		assertThat(golden("SYN-FX-000001", "contact_block_reason")).isEqualTo("deceased");
		assertThat(golden("SYN-FX-000001", "deceased_date")).isEqualTo("2026-11-30");
		assertThat(golden("SYN-FX-000001", "outreach_consent")).isEqualTo("granted");
	}

	@Test
	void memberWithZeroGapsIsStoredWithAnEmptyGapList() throws Exception {
		ingest(port, tenant, MEMBERS, fixture("synthetic_members.json"));
		assertThat(golden("SYN-FX-000002", "gaps")).isEqualTo("[]");
		assertThat(golden("SYN-FX-000002", "contactable")).isEqualTo("true");
		assertThat(golden("SYN-FX-000002", "outreach_consent")).isEqualTo("unknown");
	}

	@Test
	void informationalClaimsDoNotCloseAnOpenGap() throws Exception {
		ingest(port, tenant, MEMBERS, fixture("synthetic_members.json"));
		JsonNode claims = ingest(port, tenant, CLAIMS, fixture("synthetic_claims.json"));
		assertThat(claims.get("inserted").asInt()).isEqualTo(2);
		assertThat(golden("SYN-FX-000003", "gaps"))
			.isEqualTo("[{\"code\": \"GSD\", \"status\": \"open\", \"closed_by_service_date\": null}]");
	}

	// --- merge behaviour through the API ----------------------------------------------

	@Test
	void claimForAMemberNotYetLoadedAppliesWhenTheMemberArrives() throws Exception {
		byte[] claim = """
				{"data":[{"mbr_id":"SYN-FX-200001","code":"GSD","service_date":"2026-12-10",
				          "received_date":"2026-12-12","note":"closes_gap"}]}
				""".getBytes(StandardCharsets.UTF_8);
		assertThat(ingest(port, tenant, CLAIMS, claim).get("inserted").asInt()).isEqualTo(1);
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isZero();

		ingest(port, tenant, MEMBERS, page("2026-12-11", member("SYN-FX-200001", "Late", "(555) 010-2001", "C.")));
		assertThat(golden("SYN-FX-200001", "gaps")).contains("\"status\": \"closed\"");
	}

	@Test
	void sameContentInALaterSnapshotOnlyRaisesSnapshotDateAndNewestSnapshotWins() throws Exception {
		String v1 = member("SYN-FX-300001", "Snap", "(555) 010-3001", "First CM");
		JsonNode first = ingest(port, tenant, MEMBERS, page("2026-12-11", v1));
		assertThat(first.get("inserted").asInt()).isEqualTo(1);

		JsonNode again = ingest(port, tenant, MEMBERS, page("2026-12-15", v1));
		assertThat(again.get("inserted").asInt()).isZero();
		assertThat(again.get("unchanged").asInt()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT snapshot_date::text FROM source_records WHERE tenant_id = :t")
			.param("t", tenant.id()).query(String.class).single()).isEqualTo("2026-12-15");

		// Changed content from an OLDER snapshot, sent last: stored, but does not win.
		String older = member("SYN-FX-300001", "Snap", "(555) 010-3001", "Older CM");
		JsonNode late = ingest(port, tenant, MEMBERS, page("2026-12-01", older));
		assertThat(late.get("inserted").asInt()).isEqualTo(1);
		assertThat(count(jdbc, "SELECT count(*) FROM source_records WHERE tenant_id = :t", tenant.id())).isEqualTo(2);
		assertThat(golden("SYN-FX-300001", "care_manager")).isEqualTo("First CM");
	}

	@Test
	void splitOverrideReversesAWrongMergeWithoutLosingSourceRecords() throws Exception {
		ingest(port, tenant, MEMBERS, page("2026-12-11", member("SYN-FX-400001", "Bill", "(555) 010-4001", "A."),
				member("SYN-FX-400002", "William", "(555) 010-4001", "B.")));
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(1);

		jdbc.sql("""
				INSERT INTO merge_overrides (tenant_id, action, source_a, mbr_id_a, source_b, mbr_id_b, note)
				VALUES (:t, 'split', 'fixture', 'SYN-FX-400001', 'fixture', 'SYN-FX-400002', 'review')
				""").param("t", tenant.id()).update();
		rebuilder.rebuildNow(tenant.id(), Set.of("SYN-FX-400001"));
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(2);
		assertThat(count(jdbc, "SELECT count(*) FROM source_records WHERE tenant_id = :t", tenant.id())).isEqualTo(2);

		// A replay does not undo the split.
		ingest(port, tenant, MEMBERS, page("2026-12-11", member("SYN-FX-400001", "Bill", "(555) 010-4001", "A."),
				member("SYN-FX-400002", "William", "(555) 010-4001", "B.")));
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(2);

		// Revoking the override and rebuilding merges them again.
		jdbc.sql("UPDATE merge_overrides SET revoked_at = now() WHERE tenant_id = :t").param("t", tenant.id()).update();
		rebuilder.rebuildNow(tenant.id(), Set.of("SYN-FX-400001"));
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(1);
	}

	// --- tenancy and logs -------------------------------------------------------------

	@Test
	void tenantsAreIsolated() throws Exception {
		Tenant other = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, tenant, MEMBERS, fixture("synthetic_members.json"));
		assertThat(state(jdbc, other.id())).isEmpty();

		ingest(port, other, MEMBERS, fixture("synthetic_members.json"));
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", tenant.id())).isEqualTo(3);
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", other.id())).isEqualTo(3);
		List<UUID> shared = jdbc.sql("""
				SELECT a.golden_id FROM golden_members a JOIN golden_members b ON a.golden_id = b.golden_id
				WHERE a.tenant_id = :a AND b.tenant_id = :b
				""").param("a", tenant.id()).param("b", other.id()).query(UUID.class).list();
		assertThat(shared).isEmpty();
	}

	@Test
	void logsCarryNoMemberData(CapturedOutput output) throws Exception {
		for (String f : IngestTestSupport.ALL_FILES) {
			ingest(port, tenant, IngestTestSupport.pathFor(f), dataFile(f));
		}
		post(port, MEMBERS, bearer(tenant.ingestKey()), "{\"data\":[{\"first_name\":\"Zelda\"".getBytes());
		assertThat(output.getAll()).contains("Ingest run")
			.doesNotContain("SYN-M-")
			.doesNotContain("Zelda")
			.doesNotContain("Lindgren")
			.doesNotContain("555-0169")
			.doesNotContain("Engström")
			.doesNotContain(tenant.ingestKey());
	}

}
