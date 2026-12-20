package com.ingest.service;

import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.post;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.auth.ApiKeyHasher;
import com.ingest.service.auth.ApiKeyRepository;
import com.ingest.service.auth.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Helpers for ingest integration tests: fresh tenants, files, state snapshots. */
final class IngestTestSupport {

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final List<String> MEMBER_FILES = List.of("members_page_1.json", "members_page_2.json",
			"members_page_3.json", "members_page_4.json", "members_page_5.json");

	static final String CLAIMS_FILE = "recent_claims.json";

	static final List<String> ALL_FILES = List.of("members_page_1.json", "members_page_2.json",
			"members_page_3.json", "members_page_4.json", "members_page_5.json", CLAIMS_FILE);

	private IngestTestSupport() {
	}

	/** A new tenant with its own throwaway ingest, reader and admin keys, so each test starts empty. */
	record Tenant(UUID id, String ingestKey, String readerKey, String adminKey) {
	}

	static Tenant newTenant(ApiKeyRepository keys, JdbcClient jdbc) {
		String name = "it-" + UUID.randomUUID();
		String key = "it-ingest-" + UUID.randomUUID();
		String reader = "it-reader-" + UUID.randomUUID();
		keys.ensureKey(name, Role.INGEST, ApiKeyHasher.hash(key));
		keys.ensureKey(name, Role.READER, ApiKeyHasher.hash(reader));
		String admin = "it-admin-" + UUID.randomUUID();
		keys.ensureKey(name, Role.ADMIN, ApiKeyHasher.hash(admin));
		UUID id = jdbc.sql("SELECT id FROM tenants WHERE name = :n").param("n", name).query(UUID.class).single();
		return new Tenant(id, key, reader, admin);
	}

	static byte[] dataFile(String name) throws IOException {
		return Files.readAllBytes(Path.of("data", name));
	}

	static byte[] fixture(String name) throws IOException {
		return Files.readAllBytes(Path.of("src", "test", "resources", "fixtures", name));
	}

	static String pathFor(String file) {
		return file.equals(CLAIMS_FILE) || file.contains("claims") ? "/v1/ingest/claims?source=claims"
				: "/v1/ingest/members?source=export";
	}

	static JsonNode ingest(int port, Tenant t, String path, byte[] body) throws Exception {
		var r = post(port, path, bearer(t.ingestKey()), body);
		assertThat(r.statusCode()).as("ingest status").isEqualTo(200);
		return JSON.readTree(r.body());
	}

	/** The same file with its data[] records in a random order. */
	static byte[] shuffledRecords(byte[] file, Random random) {
		ObjectNode root = (ObjectNode) JSON.readTree(file);
		List<JsonNode> records = new ArrayList<>();
		root.get("data").values().forEach(records::add);
		Collections.shuffle(records, random);
		ArrayNode data = JSON.createArrayNode();
		records.forEach(data::add);
		root.set("data", data);
		return JSON.writeValueAsBytes(root);
	}

	/**
	 * Everything ingest produces for a tenant, minus run ids and wall-clock times: golden
	 * records, source records (with their links) and claims, in a fixed order.
	 */
	static List<String> state(JdbcClient jdbc, UUID tenant) {
		List<String> out = new ArrayList<>();
		out.addAll(jdbc.sql("""
				SELECT (to_jsonb(g) - 'rebuilt_at' - 'tenant_id')::text FROM golden_members g
				WHERE tenant_id = :t ORDER BY golden_id
				""").param("t", tenant).query(String.class).list());
		out.addAll(jdbc.sql("""
				SELECT (to_jsonb(s) - 'id' - 'tenant_id' - 'first_run_id' - 'created_at')::text FROM source_records s
				WHERE tenant_id = :t ORDER BY source, mbr_id, content_hash
				""").param("t", tenant).query(String.class).list());
		out.addAll(jdbc.sql("""
				SELECT (to_jsonb(c) - 'id' - 'tenant_id' - 'first_run_id' - 'created_at')::text FROM claims c
				WHERE tenant_id = :t ORDER BY source, mbr_id, code, service_date
				""").param("t", tenant).query(String.class).list());
		return out;
	}

	/** Removes all ingested data of one tenant (test only), keeping the tenant and its keys. */
	static void wipe(JdbcClient jdbc, UUID tenant) {
		for (String table : List.of("rejects", "golden_members", "claims", "source_records", "ingest_runs")) {
			jdbc.sql("DELETE FROM " + table + " WHERE tenant_id = :t").param("t", tenant).update();
		}
	}

	static long count(JdbcClient jdbc, String sql, UUID tenant) {
		return jdbc.sql(sql).param("t", tenant).query(Long.class).single();
	}

}
