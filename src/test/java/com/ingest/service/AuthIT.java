package com.ingest.service;

import static com.ingest.service.HttpTestSupport.basic;
import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.get;
import static com.ingest.service.HttpTestSupport.getWithAuth;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ingest.service.auth.ApiKeyBootstrap;
import com.ingest.service.auth.ApiKeyHasher;
import com.ingest.service.auth.TenantPrincipal;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import({ TestcontainersConfiguration.class, AuthIT.ProbeController.class })
class AuthIT {

	/** Test-only endpoints, one per protected area, that echo the resolved tenant. */
	@RestController
	static class ProbeController {

		@GetMapping({ "/v1/ingest/_probe", "/v1/members/_probe", "/v1/outreach/_probe", "/admin/_probe" })
		Map<String, Object> probe(@AuthenticationPrincipal TenantPrincipal principal) {
			return Map.of("tenant", principal.tenantId(), "role", principal.role());
		}

	}

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyBootstrap bootstrap;

	@Test
	void missingKeyIs401ProblemJson() throws Exception {
		HttpResponse<String> r = get(port, "/v1/members/_probe");
		assertThat(r.statusCode()).isEqualTo(401);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(
				ct -> assertThat(ct).startsWith("application/problem+json"));
		assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
	}

	@Test
	void invalidKeyIs401AndKeyIsNotEchoed() throws Exception {
		String wrong = "not-a-real-key-1234567890abcdefghij";
		HttpResponse<String> r = getWithAuth(port, "/v1/members/_probe", bearer(wrong));
		assertThat(r.statusCode()).isEqualTo(401);
		assertThat(r.body()).doesNotContain(wrong);
	}

	@Test
	void revokedKeyIs401() throws Exception {
		String revoked = "test-a-revoked-000000000000000000000";
		jdbc.sql("""
				INSERT INTO api_keys (tenant_id, key_hash, role, revoked_at)
				SELECT id, :hash, 'reader', now() FROM tenants WHERE name = 'tenant-a'
				""").param("hash", ApiKeyHasher.hash(revoked)).update();
		assertThat(getWithAuth(port, "/v1/members/_probe", bearer(revoked)).statusCode()).isEqualTo(401);
	}

	@Test
	void readerReachesReaderEndpointsWithItsOwnTenant() throws Exception {
		HttpResponse<String> r = getWithAuth(port, "/v1/members/_probe", bearer(TestKeys.A_READER));
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).contains(tenantId("tenant-a").toString()).contains("READER");
		assertThat(getWithAuth(port, "/v1/outreach/_probe", bearer(TestKeys.A_READER)).statusCode()).isEqualTo(200);

		HttpResponse<String> b = getWithAuth(port, "/v1/members/_probe", bearer(TestKeys.B_READER));
		assertThat(b.body()).contains(tenantId("tenant-b").toString());
	}

	@Test
	void wrongRoleIs403() throws Exception {
		assertThat(getWithAuth(port, "/v1/ingest/_probe", bearer(TestKeys.A_READER)).statusCode()).isEqualTo(403);
		assertThat(getWithAuth(port, "/v1/members/_probe", bearer(TestKeys.A_INGEST)).statusCode()).isEqualTo(403);
		assertThat(getWithAuth(port, "/v1/ingest/_probe", bearer(TestKeys.A_INGEST)).statusCode()).isEqualTo(200);
	}

	@Test
	void adminUsesBasicWithAdminKeyAsPassword() throws Exception {
		assertThat(getWithAuth(port, "/admin/_probe", basic("admin", TestKeys.A_ADMIN)).statusCode()).isEqualTo(200);
		assertThat(getWithAuth(port, "/admin/_probe", basic("admin", TestKeys.A_READER)).statusCode()).isEqualTo(403);
		assertThat(getWithAuth(port, "/admin/_probe", basic("admin", "wrong-wrong-wrong-wrong-wrong-wrong"))
			.statusCode()).isEqualTo(401);
		HttpResponse<String> none = get(port, "/admin/_probe");
		assertThat(none.statusCode()).isEqualTo(401);
		assertThat(none.headers().firstValue("WWW-Authenticate")).hasValue("Basic realm=\"admin\"");
	}

	@Test
	void onlyHashesAreStoredAndBootstrapIsIdempotent() throws Exception {
		long before = jdbc.sql("SELECT count(*) FROM api_keys").query(Long.class).single();
		bootstrap.run(null);
		long after = jdbc.sql("SELECT count(*) FROM api_keys").query(Long.class).single();
		assertThat(after).isEqualTo(before);
		long plaintext = jdbc.sql("SELECT count(*) FROM api_keys WHERE key_hash IN (:keys)")
			.param("keys", java.util.List.of(TestKeys.A_INGEST, TestKeys.A_READER, TestKeys.A_ADMIN, TestKeys.B_READER))
			.query(Long.class).single();
		assertThat(plaintext).isZero();
	}

	private UUID tenantId(String name) {
		return jdbc.sql("SELECT id FROM tenants WHERE name = :n").param("n", name).query(UUID.class).single();
	}

}
