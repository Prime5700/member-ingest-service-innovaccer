package com.ingest.service;

import static com.ingest.service.HttpTestSupport.basic;
import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.post;
import static com.ingest.service.IngestTestSupport.ALL_FILES;
import static com.ingest.service.IngestTestSupport.JSON;
import static com.ingest.service.IngestTestSupport.dataFile;
import static com.ingest.service.IngestTestSupport.ingest;
import static com.ingest.service.IngestTestSupport.pathFor;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.IngestTestSupport.Tenant;
import com.ingest.service.auth.ApiKeyRepository;

import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminStatusIT {

	private static final HttpClient CLIENT = HttpClient.newHttpClient();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	Tenant tenant;

	@BeforeAll
	void loadRealFilesPlusOneBadPageAndOneBrokenBody() throws Exception {
		tenant = IngestTestSupport.newTenant(keys, jdbc);
		for (String f : ALL_FILES) {
			ingest(port, tenant, pathFor(f), dataFile(f));
		}
		byte[] badPage = """
				{"snapshot_date":"2026-12-11","data":[{"mbr_id":"SYN-FX-900001","last_name":"Nobody"}]}
				""".getBytes(StandardCharsets.UTF_8);
		ingest(port, tenant, "/v1/ingest/members?source=export", badPage);
		post(port, "/v1/ingest/claims?source=claims", bearer(tenant.ingestKey()), "not json".getBytes());
	}

	private HttpResponse<String> status(String key, String accept) throws Exception {
		var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/admin/status"))
			.header("Authorization", basic("admin", key));
		if (accept != null) {
			builder.header("Accept", accept);
		}
		return CLIENT.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void jsonStatusMatchesTheRealFiles() throws Exception {
		HttpResponse<String> r = status(tenant.adminKey(), "application/json");
		assertThat(r.statusCode()).isEqualTo(200);
		JsonNode s = JSON.readTree(r.body());
		JsonNode t = s.get("totals");
		assertThat(t.get("source_records").asInt()).isEqualTo(115);
		assertThat(t.get("golden_records").asInt()).isEqualTo(112);
		assertThat(t.get("claims").asInt()).isEqualTo(8);
		assertThat(t.get("claims_waiting_for_member").asInt()).isZero();
		assertThat(t.get("not_contactable_revoked").asInt()).isEqualTo(12);
		assertThat(t.get("not_contactable_deceased").asInt()).isZero();
		assertThat(t.get("priority_list").asInt()).isEqualTo(98);

		// 6 good runs, 1 run with a reject, 1 failed run.
		assertThat(s.get("runs").size()).isEqualTo(8);
		long failed = 0;
		for (JsonNode run : s.get("runs").values()) {
			if (run.get("status").asString().equals("failed")) {
				failed++;
				assertThat(run.get("error_code").asString()).isEqualTo("invalid_body");
			}
		}
		assertThat(failed).isEqualTo(1);
		assertThat(s.get("rejects").toString()).contains("\"record_index\":0").contains("missing_field:first_name");

		// Bill/William care managers conflict; two future contact times are flagged.
		assertThat(s.get("conflicts").toString()).contains("\"field\":\"care_manager\"").contains("Engström K.");
		long future = 0;
		for (JsonNode f : s.get("flags").values()) {
			if (f.get("code").asString().equals("future_last_contact_at")) {
				future++;
			}
		}
		assertThat(future).isEqualTo(2);
		assertThat(r.body()).doesNotContain("SYN-").doesNotContain("Lindgren").doesNotContain(") 555-");
	}

	@Test
	void plainCurlGetsJson() throws Exception {
		HttpResponse<String> r = status(tenant.adminKey(), "*/*");
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
				ct -> assertThat(ct).startsWith("application/json"));
	}

	@Test
	void browsersGetAScriptFreeHtmlPageWithoutMemberData() throws Exception {
		HttpResponse<String> r = status(tenant.adminKey(), "text/html,application/xhtml+xml,*/*;q=0.8");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
				ct -> assertThat(ct).startsWith("text/html"));
		assertThat(r.headers().firstValue("Content-Security-Policy")).hasValueSatisfying(
				csp -> assertThat(csp).contains("default-src 'none'"));
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(
				cc -> assertThat(cc).contains("no-store"));
		assertThat(r.body()).contains("<h1>Ingest status</h1>")
			.contains("<td>115</td>")
			.contains("missing_field:first_name")
			.contains("Engstr&ouml;m K.")
			.doesNotContain("<script")
			.doesNotContain("SYN-")
			.doesNotContain("Lindgren")
			.doesNotContain(") 555-");
	}

	@Test
	void overridesAreListedByGoldenId() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, t, "/v1/ingest/members?source=fixture", IngestTestSupport.fixture("synthetic_members.json"));
		jdbc.sql("""
				INSERT INTO merge_overrides (tenant_id, action, source_a, mbr_id_a, source_b, mbr_id_b)
				VALUES (:t, 'split', 'fixture', 'SYN-FX-000001', 'fixture', 'SYN-FX-000002')
				""").param("t", t.id()).update();
		JsonNode s = JSON.readTree(status(t.adminKey(), null).body());
		assertThat(s.get("overrides").size()).isEqualTo(1);
		JsonNode o = s.get("overrides").get(0);
		assertThat(o.get("action").asString()).isEqualTo("split");
		assertThat(o.get("golden_id_a").asString()).isNotBlank();
		assertThat(o.toString()).doesNotContain("SYN-");
	}

	@Test
	void eachAdminSeesOnlyItsOwnTenant() throws Exception {
		Tenant other = IngestTestSupport.newTenant(keys, jdbc);
		JsonNode s = JSON.readTree(status(other.adminKey(), "application/json").body());
		assertThat(s.get("totals").get("source_records").asInt()).isZero();
		assertThat(s.get("runs").size()).isZero();
	}

	@Test
	void onlyAdminKeysGetIn() throws Exception {
		assertThat(status(tenant.readerKey(), null).statusCode()).isEqualTo(403);
		assertThat(status(tenant.ingestKey(), null).statusCode()).isEqualTo(403);
		assertThat(status("wrong-wrong-wrong-wrong-wrong-wrong", null).statusCode()).isEqualTo(401);
	}

}
