package com.ingest.service;

import static com.ingest.service.HttpTestSupport.bearer;
import static com.ingest.service.HttpTestSupport.post;
import static com.ingest.service.IngestTestSupport.ALL_FILES;
import static com.ingest.service.IngestTestSupport.JSON;
import static com.ingest.service.IngestTestSupport.dataFile;
import static com.ingest.service.IngestTestSupport.ingest;
import static com.ingest.service.IngestTestSupport.pathFor;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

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
import com.ingest.service.member.MemberRepository;
import com.ingest.service.outreach.PriorityRanker;

import tools.jackson.databind.JsonNode;

/** POST /v1/outreach/todays-20 with the boost ON and the run date pinned to 2026-12-21. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { TestKeys.BOOTSTRAP, "BOOST_ENABLED=true", "RUN_DATE_OVERRIDE=2026-12-21" })
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TodaysTwentyIT {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	@Autowired
	MemberRepository members;

	@Autowired
	PriorityRanker ranker;

	Tenant real;

	@BeforeAll
	void loadRealFiles() throws Exception {
		real = IngestTestSupport.newTenant(keys, jdbc);
		for (String f : ALL_FILES) {
			ingest(port, real, pathFor(f), dataFile(f));
		}
	}

	private JsonNode call(Tenant t, String path, String body) throws Exception {
		var r = post(port, path, bearer(t.readerKey()), body.getBytes(StandardCharsets.UTF_8));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body());
	}

	private static List<String> texts(JsonNode array, String field) {
		List<String> out = new ArrayList<>();
		array.values().forEach(n -> out.add(n.get(field).asString()));
		return out;
	}

	private static String member(int n, String last, String careManager, int tier, String consent, String deceased) {
		return """
				{"mbr_id":"SYN-T20-%03d","first_name":"Synth","last_name":"%s","sex":"F","birth_year":1950,
				 "preferred_language":"en","phone":"(555) 020-0%03d","care_manager":"%s","risk_tier":%d,
				 "open_gaps":["GSD"],"last_contact_at":null,"last_contact_outcome":null,
				 "outreach_consent":"%s","deceased_date":%s}
				""".formatted(n, last, n, careManager, tier, consent, deceased);
	}

	private static byte[] page(String snapshotDate, List<String> records) {
		return ("{\"snapshot_date\":\"" + snapshotDate + "\",\"data\":[" + String.join(",", records) + "]}")
			.getBytes(StandardCharsets.UTF_8);
	}

	@Test
	void existingPriorityListIsUnchangedWhenTheBoostIsOn() throws Exception {
		var candidates = members.priorityCandidates(real.id(), null).stream()
			.map(r -> new PriorityRanker.Candidate(r.goldenId(), r.contactable(), r.riskTier(), r.openGaps().size(),
					r.lastContactAt()))
			.toList();
		List<String> expected = ranker.rank(candidates).stream().map(c -> c.goldenId().toString()).toList();

		JsonNode list = call(real, "/v1/outreach/priority", "{\"limit\":200}");
		assertThat(list.get("total").asInt()).isEqualTo(98);
		assertThat(texts(list.get("items"), "golden_id")).isEqualTo(expected);
		assertThat(list.get("items").get(0).has("final_score")).isFalse();
	}

	@Test
	void whenAllGapsAreInMeasureYear2026_boostedOrderEqualsUnboostedOrder() throws Exception {
		JsonNode list = call(real, "/v1/outreach/todays-20", "");
		assertThat(list.get("run_date").asString()).isEqualTo("2026-12-21");
		assertThat(list.get("boost_enabled").asBoolean()).isTrue();
		assertThat(texts(list.get("care_managers"), "care_manager")).containsExactly("Alvarez R.", "Brooks T.",
				"Dube N.", "Engström K.", "Huang J.", "Jackson D.");
		int listed = 0;
		for (JsonNode group : list.get("care_managers").values()) {
			for (JsonNode m : group.get("members").values()) {
				assertThat(m.get("boost_applied").asBoolean()).isTrue();
				assertThat(m.get("days_to_measure_year_end").asInt()).isEqualTo(10);
				assertThat(m.get("final_score").decimalValue())
					.isEqualByComparingTo(m.get("base_score").decimalValue().multiply(new java.math.BigDecimal("1.5")));
			}
			JsonNode unboosted = call(real, "/v1/outreach/priority",
					"{\"limit\":20,\"care_manager\":\"" + group.get("care_manager").asString() + "\"}");
			assertThat(texts(group.get("members"), "golden_id")).isEqualTo(texts(unboosted.get("items"), "golden_id"));
			listed += group.get("members").size();
		}
		assertThat(listed).isEqualTo(98); // no care manager has more than 20 in the real files
	}

	@Test
	void atMost20PerCareManagerAndRevokedOrDeceasedNeverAppear() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		List<String> records = new ArrayList<>();
		for (int i = 1; i <= 25; i++) {
			records.add(member(i, "Listed", "Cap C.", 2, "granted", "null"));
		}
		records.add(member(26, "Revoked", "Cap C.", 4, "revoked", "null"));
		records.add(member(27, "Deceased", "Cap C.", 4, "granted", "\"2026-11-30\""));
		records.add(member(28, "Other", "Other O.", 1, "unknown", "null"));
		ingest(port, t, "/v1/ingest/members?source=fixture", page("2026-12-11", records));

		JsonNode list = call(t, "/v1/outreach/todays-20", "{}");
		assertThat(texts(list.get("care_managers"), "care_manager")).containsExactly("Cap C.", "Other O.");
		JsonNode cap = list.get("care_managers").get(0);
		assertThat(cap.get("eligible").asInt()).isEqualTo(25);
		assertThat(cap.get("members").size()).isEqualTo(20);
		assertThat(texts(cap.get("members"), "display_name")).containsOnly("Synth Listed");

		JsonNode one = call(t, "/v1/outreach/todays-20", "{\"care_manager\":\"other o.\"}");
		assertThat(texts(one.get("care_managers"), "care_manager")).containsExactly("Other O.");
	}

	@Test
	void boostReordersACareManagerWhenOneGapIsIn2027() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		ingest(port, t, "/v1/ingest/members?source=fixture", page("2027-01-04",
				List.of(member(1, "TierFourIn2027", "Pin P.", 4, "granted", "null"))));
		ingest(port, t, "/v1/ingest/members?source=fixture", page("2026-12-11",
				List.of(member(2, "TierThree", "Pin P.", 3, "granted", "null"),
						member(3, "TierTwo", "Pin P.", 2, "granted", "null"),
						member(4, "TierOne", "Pin P.", 1, "granted", "null"))));

		assertThat(texts(call(t, "/v1/outreach/priority", "{}").get("items"), "display_name"))
			.containsExactly("Synth TierFourIn2027", "Synth TierThree", "Synth TierTwo", "Synth TierOne");

		JsonNode pinned = call(t, "/v1/outreach/todays-20", "{}").get("care_managers").get(0).get("members");
		assertThat(texts(pinned, "display_name"))
			.containsExactly("Synth TierThree", "Synth TierFourIn2027", "Synth TierTwo", "Synth TierOne");
		assertThat(pinned.get(0).get("boost_applied").asBoolean()).isTrue();
		assertThat(pinned.get(1).get("boost_applied").asBoolean()).isFalse();
		assertThat(pinned.get(1).get("measure_year").asInt()).isEqualTo(2027);
		assertThat(pinned.get(1).get("days_to_measure_year_end").asInt()).isEqualTo(375);
	}

	@Test
	void onlyReaderKeysMayCallIt() throws Exception {
		assertThat(post(port, "/v1/outreach/todays-20", bearer(real.ingestKey()), new byte[0]).statusCode())
			.isEqualTo(403);
		assertThat(post(port, "/v1/outreach/todays-20", null, new byte[0]).statusCode()).isEqualTo(401);
	}

}
