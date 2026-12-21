package com.ingest.service;

import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.getWithAuth;
import static com.ingest.service.HttpTestSupport.post;
import static com.ingest.service.IngestTestSupport.ALL_FILES;
import static com.ingest.service.IngestTestSupport.JSON;
import static com.ingest.service.IngestTestSupport.count;
import static com.ingest.service.IngestTestSupport.dataFile;
import static com.ingest.service.IngestTestSupport.fixture;
import static com.ingest.service.IngestTestSupport.ingest;
import static com.ingest.service.IngestTestSupport.pathFor;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
import com.ingest.service.merge.GoldenBackfill;
import com.ingest.service.merge.GoldenRecordBuilder;

import tools.jackson.databind.JsonNode;

/** Lookup, search and the priority list, on the real files in data/ (loaded once). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MemberAndPriorityIT {

	private static final Instant FUTURE_FROM = Instant.parse("2026-12-18T00:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	@Autowired
	GoldenBackfill backfill;

	Tenant tenant;

	@BeforeAll
	void loadRealFiles() throws Exception {
		tenant = IngestTestSupport.newTenant(keys, jdbc);
		for (String f : ALL_FILES) {
			ingest(port, tenant, pathFor(f), dataFile(f));
		}
	}

	private HttpResponse<String> call(Tenant t, String path, String body) throws Exception {
		return post(port, path, bearer(t.readerKey()), body.getBytes(StandardCharsets.UTF_8));
	}

	private JsonNode ok(Tenant t, String path, String body) throws Exception {
		HttpResponse<String> r = call(t, path, body);
		assertThat(r.statusCode()).as("%s %s", path, r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	private JsonNode lookup(String mbrId) throws Exception {
		return ok(tenant, "/v1/members/lookup", "{\"mbr_id\":\"" + mbrId + "\"}");
	}

	// --- lookup and fetch -------------------------------------------------------------

	@Test
	void lookupByAnyOfAPersonsIdsReturnsTheSameRecord() throws Exception {
		for (String[] pair : List.of(new String[] { "SYN-M-978123", "SYN-M-922659" },
				new String[] { "SYN-M-972274", "SYN-M-099791" }, new String[] { "SYN-M-250569", "SYN-M-026924" })) {
			JsonNode a = lookup(pair[0]);
			JsonNode b = lookup(pair[1]);
			assertThat(a).isEqualTo(b);
			List<String> ids = new ArrayList<>();
			a.get("source_ids").values().forEach(s -> ids.add(s.get("mbr_id").asString()));
			assertThat(ids).containsExactlyInAnyOrder(pair[0], pair[1]);
		}
		// Bill/William tie: the lowest mbr_id (William's record) supplies the served fields.
		JsonNode lindgren = lookup("SYN-M-978123");
		assertThat(lindgren.get("display_name").asString()).isEqualTo("William Lindgren");
		assertThat(lindgren.get("care_manager").asString()).isEqualTo("Alvarez R.");
		assertThat(lindgren.has("conflicts")).isFalse();
	}

	@Test
	void lookupOfSyn250569ShowsBcseClosedByTheClaimOnItsPartner() throws Exception {
		JsonNode m = lookup("SYN-M-250569");
		assertThat(m.get("gaps").toString())
			.isEqualTo("[{\"code\":\"BCS-E\",\"status\":\"closed\",\"closed_by_service_date\":\"2026-12-12\"}]");
		assertThat(m.get("open_gaps").size()).isZero();
	}

	@Test
	void everyMemberResponseCarriesConsentDeceasedAndContactability() throws Exception {
		JsonNode m = lookup("SYN-M-916766");
		for (String field : List.of("golden_id", "display_name", "phone", "preferred_language", "contactable",
				"contact_block_reason", "outreach_consent", "deceased", "deceased_date", "risk_tier", "care_manager",
				"open_gaps", "gaps", "last_contact", "flags", "source_ids")) {
			assertThat(m.has(field)).as(field).isTrue();
		}
		assertThat(m.get("deceased").asBoolean()).isFalse();
		// Sent as 10:28 at -06:00; served in UTC.
		String at = m.get("last_contact").get("at").asString();
		assertThat(at).endsWith("Z");
		assertThat(OffsetDateTime.parse(at).toInstant()).isEqualTo(Instant.parse("2026-09-23T16:28:00Z"));
	}

	@Test
	void sourceNarrowsALookup() throws Exception {
		assertThat(call(tenant, "/v1/members/lookup", "{\"mbr_id\":\"SYN-M-916766\",\"source\":\"export\"}")
			.statusCode()).isEqualTo(200);
		assertThat(call(tenant, "/v1/members/lookup", "{\"mbr_id\":\"SYN-M-916766\",\"source\":\"other\"}")
			.statusCode()).isEqualTo(404);
	}

	@Test
	void unknownOrMissingIdsGetFixedErrorsThatEchoNothing() throws Exception {
		HttpResponse<String> unknown = call(tenant, "/v1/members/lookup", "{\"mbr_id\":\"SYN-M-000000\"}");
		assertThat(unknown.statusCode()).isEqualTo(404);
		assertThat(unknown.body()).doesNotContain("SYN-M-000000");
		assertThat(call(tenant, "/v1/members/lookup", "{}").statusCode()).isEqualTo(400);
		assertThat(getWithAuth(port, "/v1/members/not-a-uuid", bearer(tenant.readerKey())).statusCode()).isEqualTo(404);
	}

	@Test
	void getByGoldenIdMatchesLookupAndIsTenantScoped() throws Exception {
		JsonNode m = lookup("SYN-M-250569");
		String path = "/v1/members/" + m.get("golden_id").asString();
		HttpResponse<String> own = getWithAuth(port, path, bearer(tenant.readerKey()));
		assertThat(own.statusCode()).isEqualTo(200);
		assertThat(JSON.readTree(own.body())).isEqualTo(m);

		Tenant other = IngestTestSupport.newTenant(keys, jdbc);
		HttpResponse<String> foreign = getWithAuth(port, path, bearer(other.readerKey()));
		assertThat(foreign.statusCode()).isEqualTo(404);
		assertThat(call(other, "/v1/members/lookup", "{\"mbr_id\":\"SYN-M-250569\"}").statusCode()).isEqualTo(404);
		assertThat(call(other, "/v1/outreach/priority", "{}").body()).contains("\"total\":0");
	}

	@Test
	void anIdUsedByTwoPeopleInDifferentSourcesNeedsTheSource() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, t, "/v1/ingest/members?source=feed-a", fixture("synthetic_members.json"));
		String other = new String(fixture("synthetic_members.json"), StandardCharsets.UTF_8)
			.replace("\"Testa\"", "\"Otra\"").replace("(555) 010-0001", "(555) 010-0099");
		ingest(port, t, "/v1/ingest/members?source=feed-b", other.getBytes(StandardCharsets.UTF_8));

		HttpResponse<String> ambiguous = call(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000001\"}");
		assertThat(ambiguous.statusCode()).isEqualTo(409);
		assertThat(ambiguous.body()).doesNotContain("SYN-FX");
		assertThat(call(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000001\",\"source\":\"feed-b\"}")
			.statusCode()).isEqualTo(200);
	}

	@Test
	void rolesAreEnforced() throws Exception {
		byte[] body = "{\"mbr_id\":\"SYN-M-916766\"}".getBytes(StandardCharsets.UTF_8);
		assertThat(post(port, "/v1/members/lookup", bearer(tenant.ingestKey()), body).statusCode()).isEqualTo(403);
		assertThat(post(port, "/v1/outreach/priority", bearer(tenant.ingestKey()), body).statusCode()).isEqualTo(403);
		assertThat(post(port, "/v1/members/lookup", null, body).statusCode()).isEqualTo(401);
		assertThat(post(port, "/v1/ingest/members?source=export", bearer(tenant.readerKey()), body).statusCode())
			.isEqualTo(403);
	}

	// --- search -----------------------------------------------------------------------

	@Test
	void searchByCareManagerIgnoresCaseAndAccentsAndPagesThroughEveryone() throws Exception {
		long expected = count(jdbc, """
				SELECT count(*) FROM golden_members WHERE tenant_id = :t AND care_manager = 'Engström K.'
				""", tenant.id());
		assertThat(expected).isPositive();

		Set<String> seen = new HashSet<>();
		String cursor = null;
		int pages = 0;
		do {
			String body = "{\"care_manager\":\"  engstrom K. \",\"limit\":7"
					+ (cursor == null ? "" : ",\"cursor\":\"" + cursor + "\"") + "}";
			JsonNode page = ok(tenant, "/v1/members/search", body);
			for (JsonNode item : page.get("items").values()) {
				assertThat(item.get("care_manager").asString()).isEqualTo("Engström K.");
				assertThat(seen.add(item.get("golden_id").asString())).isTrue();
			}
			cursor = page.get("next_cursor").isNull() ? null : page.get("next_cursor").asString();
			pages++;
		}
		while (cursor != null);
		assertThat(seen).hasSize((int) expected);
		assertThat(pages).isEqualTo((int) Math.max(1, (expected + 6) / 7));
	}

	@Test
	void searchValidatesItsInput() throws Exception {
		assertThat(call(tenant, "/v1/members/search", "{}").statusCode()).isEqualTo(400);
		assertThat(call(tenant, "/v1/members/search", "{\"care_manager\":\"Dube N.\",\"limit\":0}").statusCode())
			.isEqualTo(400);
		assertThat(call(tenant, "/v1/members/search", "{\"care_manager\":\"Dube N.\",\"cursor\":\"!!\"}")
			.statusCode()).isEqualTo(400);
		assertThat(ok(tenant, "/v1/members/search", "{\"care_manager\":\"Nobody Z.\"}").get("items").size()).isZero();
	}

	// --- priority list ----------------------------------------------------------------

	@Test
	void priorityListHas98MembersInRankOrder() throws Exception {
		JsonNode list = ok(tenant, "/v1/outreach/priority", "{\"limit\":200}");
		assertThat(list.get("total").asInt()).isEqualTo(98);
		assertThat(list.get("as_of_date").asString()).isEqualTo("2026-12-17");
		List<JsonNode> items = new ArrayList<>();
		list.get("items").values().forEach(items::add);
		assertThat(items).hasSize(98);

		for (int i = 0; i < items.size(); i++) {
			JsonNode it = items.get(i);
			assertThat(it.get("rank").asInt()).isEqualTo(i + 1);
			assertThat(it.get("contactable").asBoolean()).isTrue();
			assertThat(it.get("deceased").asBoolean()).isFalse();
			assertThat(it.get("outreach_consent").asString()).isNotEqualTo("revoked");
			assertThat(it.get("open_gaps").size()).isPositive();
			assertThat(it.has("phone")).isFalse();
			if (i > 0) {
				assertThat(compare(items.get(i - 1), it)).as("rank %d before %d", i, i + 1).isNegative();
			}
		}
		// unknown consent is not an opt-out: those members are listed.
		long unknown = items.stream().filter(it -> it.get("outreach_consent").asString().equals("unknown")).count();
		assertThat(unknown).isPositive();
		// The default page is 50; total still counts everyone.
		JsonNode firstPage = ok(tenant, "/v1/outreach/priority", "");
		assertThat(firstPage.get("items").size()).isEqualTo(50);
		assertThat(firstPage.get("total").asInt()).isEqualTo(98);
		assertThat(firstPage.get("items").get(0)).isEqualTo(items.get(0));
	}

	@Test
	void todays20BoostIsOffByDefault() throws Exception {
		JsonNode list = ok(tenant, "/v1/outreach/todays-20", "{}");
		assertThat(list.get("boost_enabled").asBoolean()).isFalse();
		JsonNode first = list.get("care_managers").get(0).get("members").get(0);
		assertThat(first.get("boost_applied").asBoolean()).isFalse();
		assertThat(first.get("final_score")).isEqualTo(first.get("base_score"));
	}

	@Test
	void futureContactTimesRankAfterRealContactTimes() throws Exception {
		JsonNode list = ok(tenant, "/v1/outreach/priority", "{\"limit\":200}");
		List<String> flagged = new ArrayList<>();
		for (JsonNode it : list.get("items").values()) {
			if (it.get("flags").toString().contains("future_last_contact_at")) {
				flagged.add(it.get("golden_id").asString());
				assertThat(stalenessBucket(it)).isEqualTo(2);
			}
		}
		assertThat(flagged).containsExactlyInAnyOrder(lookup("SYN-M-744031").get("golden_id").asString(),
				lookup("SYN-M-858695").get("golden_id").asString());
	}

	@Test
	void priorityCanBeFilteredByCareManager() throws Exception {
		JsonNode all = ok(tenant, "/v1/outreach/priority", "{\"limit\":200}");
		long expected = 0;
		for (JsonNode it : all.get("items").values()) {
			if ("Huang J.".equals(it.get("care_manager").asString())) {
				expected++;
			}
		}
		JsonNode huang = ok(tenant, "/v1/outreach/priority", "{\"care_manager\":\"huang j.\",\"limit\":200}");
		assertThat(huang.get("total").asInt()).isEqualTo((int) expected).isPositive();
		for (JsonNode it : huang.get("items").values()) {
			assertThat(it.get("care_manager").asString()).isEqualTo("Huang J.");
		}
	}

	@Test
	void deceasedAndZeroGapMembersAreNeverListed() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, t, "/v1/ingest/members?source=fixture", fixture("synthetic_members.json"));
		JsonNode deceased = ok(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000001\"}");
		assertThat(deceased.get("deceased").asBoolean()).isTrue();
		assertThat(deceased.get("contactable").asBoolean()).isFalse();
		assertThat(deceased.get("contact_block_reason").asString()).isEqualTo("deceased");

		JsonNode list = ok(t, "/v1/outreach/priority", "{}");
		assertThat(list.get("total").asInt()).isEqualTo(1);
		assertThat(list.get("items").get(0).get("golden_id").asString())
			.isEqualTo(ok(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000003\"}").get("golden_id").asString());
	}

	// --- builder version backfill -----------------------------------------------------

	@Test
	void rowsFromAnOlderBuilderAreRebuiltAtStartup() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, t, "/v1/ingest/members?source=fixture", fixture("synthetic_members.json"));
		JsonNode before = ok(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000003\"}");
		jdbc.sql("""
				UPDATE golden_members SET builder_version = 1, display_name = NULL, phone = NULL, preferred_language = NULL
				WHERE tenant_id = :t
				""").param("t", t.id()).update();

		backfill.run(null);

		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t AND builder_version = "
				+ GoldenRecordBuilder.VERSION, t.id())).isEqualTo(3);
		assertThat(ok(t, "/v1/members/lookup", "{\"mbr_id\":\"SYN-FX-000003\"}")).isEqualTo(before);
	}

	// --- independent check of the SPEC order -----------------------------------------

	/** Negative when a must come before b: tier desc, open gaps desc, staleness, golden_id. */
	private static int compare(JsonNode a, JsonNode b) {
		int tier = Integer.compare(b.get("risk_tier").asInt(), a.get("risk_tier").asInt());
		if (tier != 0) {
			return tier;
		}
		int gaps = Integer.compare(b.get("open_gaps").size(), a.get("open_gaps").size());
		if (gaps != 0) {
			return gaps;
		}
		int bucket = Integer.compare(stalenessBucket(a), stalenessBucket(b));
		if (bucket != 0) {
			return bucket;
		}
		if (stalenessBucket(a) > 0) {
			int time = contactAt(a).compareTo(contactAt(b));
			if (time != 0) {
				return time;
			}
		}
		return a.get("golden_id").asString().compareTo(b.get("golden_id").asString());
	}

	private static Instant contactAt(JsonNode item) {
		JsonNode at = item.get("last_contact").get("at");
		return at.isNull() ? null : OffsetDateTime.parse(at.asString()).toInstant();
	}

	/** 0 never contacted, 1 a real contact, 2 a contact time after the as-of date. */
	private static int stalenessBucket(JsonNode item) {
		Instant at = contactAt(item);
		return at == null ? 0 : at.isBefore(FUTURE_FROM) ? 1 : 2;
	}

}
