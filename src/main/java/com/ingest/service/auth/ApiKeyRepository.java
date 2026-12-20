package com.ingest.service.auth;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ApiKeyRepository {

	private final JdbcClient jdbc;

	public ApiKeyRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Returns the principal for a non-revoked key with this hash. */
	public Optional<TenantPrincipal> findActive(String keyHash) {
		return jdbc.sql("""
				SELECT tenant_id, role FROM api_keys
				WHERE key_hash = :hash AND revoked_at IS NULL
				""")
			.param("hash", keyHash)
			.query((rs, n) -> new TenantPrincipal(rs.getObject("tenant_id", UUID.class),
					Role.fromDb(rs.getString("role"))))
			.optional();
	}

	/** Creates the tenant and key if missing. Never changes an existing key. */
	@Transactional
	public void ensureKey(String tenantName, Role role, String keyHash) {
		jdbc.sql("INSERT INTO tenants (name) VALUES (:name) ON CONFLICT (name) DO NOTHING")
			.param("name", tenantName)
			.update();
		jdbc.sql("""
				INSERT INTO api_keys (tenant_id, key_hash, role)
				SELECT id, :hash, :role FROM tenants WHERE name = :name
				ON CONFLICT (key_hash) DO NOTHING
				""")
			.param("hash", keyHash)
			.param("role", role.dbValue())
			.param("name", tenantName)
			.update();
	}

}
