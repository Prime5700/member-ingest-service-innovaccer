package com.ingest.service;

import static com.ingest.service.HttpTestSupport.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
class HealthAndRootIT {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Test
	void healthzAndReadyzNeedNoKey() throws Exception {
		HttpResponse<String> live = get(port, "/healthz");
		assertThat(live.statusCode()).isEqualTo(200);
		assertThat(live.body()).contains("\"status\":\"UP\"");

		HttpResponse<String> ready = get(port, "/readyz");
		assertThat(ready.statusCode()).isEqualTo(200);
		assertThat(ready.body()).contains("\"database\":\"UP\"");
	}

	@Test
	void rootPageIsPublicHtmlWithoutMemberData() throws Exception {
		HttpResponse<String> root = get(port, "/");
		assertThat(root.statusCode()).isEqualTo(200);
		assertThat(root.headers().firstValue("Content-Type")).hasValueSatisfying(
				ct -> assertThat(ct).startsWith("text/html"));
		assertThat(root.body()).contains("/v1/members/lookup").doesNotContain("SYN-M-");
	}

	@Test
	void migrationsCreatedTheSchema() {
		var tables = jdbc.sql("""
				SELECT table_name FROM information_schema.tables
				WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
				""").query(String.class).set();
		assertThat(tables).containsExactlyInAnyOrder("tenants", "api_keys", "ingest_runs", "source_records",
				"golden_members", "claims", "rejects", "merge_overrides");
	}

	@Test
	void everyTableButTenantsCarriesTenantId() {
		var missing = jdbc.sql("""
				SELECT t.table_name FROM information_schema.tables t
				WHERE t.table_schema = 'public'
				  AND t.table_name NOT IN ('tenants', 'flyway_schema_history')
				  AND NOT EXISTS (SELECT 1 FROM information_schema.columns c
				                  WHERE c.table_name = t.table_name AND c.column_name = 'tenant_id')
				""").query(String.class).list();
		assertThat(missing).isEmpty();
	}

	@Test
	void unknownPathWithoutKeyGets401NotAStackTrace() throws Exception {
		HttpResponse<String> r = get(port, "/does-not-exist");
		assertThat(r.statusCode()).isEqualTo(401);
		assertThat(r.body()).doesNotContain("trace").doesNotContain("Exception");
	}

}
