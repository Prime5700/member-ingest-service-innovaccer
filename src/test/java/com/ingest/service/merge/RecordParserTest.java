package com.ingest.service.merge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RecordParserTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String VALID = """
			{"mbr_id":"SYN-T-1","first_name":"Ana","last_name":"Lopez","sex":"F","birth_year":1950,
			 "preferred_language":"en","phone":"(404) 555-0100","care_manager":"Huang J.","risk_tier":2,
			 "open_gaps":["GSD"],"last_contact_at":"2026-10-01T10:00:00-05:00","last_contact_outcome":"reached",
			 "outreach_consent":"unknown","deceased_date":null}
			""";

	private static JsonNode with(String field, Object value) {
		var node = (tools.jackson.databind.node.ObjectNode) JSON.readTree(VALID);
		node.set(field, JSON.valueToTree(value));
		return node;
	}

	@Test
	void validMemberParses() {
		var p = MemberRecordParser.parse(JSON.readTree(VALID));
		assertThat(p.rejected()).isFalse();
		assertThat(p.value().consent()).isEqualTo(Consent.UNKNOWN);
		assertThat(p.value().lastContactAt().getOffset().getTotalSeconds()).isEqualTo(-5 * 3600);
	}

	@Test
	void rejectReasonsNameTheFieldButNeverTheValue() {
		assertThat(MemberRecordParser.parse(with("first_name", null)).rejectReason())
			.isEqualTo("missing_field:first_name");
		assertThat(MemberRecordParser.parse(with("phone", "555-0100")).rejectReason())
			.isEqualTo("invalid_field:phone");
		assertThat(MemberRecordParser.parse(with("outreach_consent", "maybe")).rejectReason())
			.isEqualTo("invalid_field:outreach_consent");
		assertThat(MemberRecordParser.parse(with("outreach_consent", null)).rejectReason())
			.isEqualTo("missing_field:outreach_consent");
		assertThat(MemberRecordParser.parse(with("last_contact_at", "2026-10-01T10:00:00")).rejectReason())
			.isEqualTo("invalid_field:last_contact_at");
		assertThat(MemberRecordParser.parse(with("birth_year", "1950")).rejectReason())
			.isEqualTo("invalid_field:birth_year");
		assertThat(MemberRecordParser.parse(JSON.readTree("[1]")).rejectReason()).isEqualTo("invalid_record:record");
	}

	@Test
	void claimNoteMustBeKnown() {
		var ok = ClaimRecordParser.parse("claims", JSON.readTree("""
				{"mbr_id":"SYN-T-1","code":"GSD","service_date":"2026-12-13","received_date":"2026-12-14","note":"closes_gap"}
				"""));
		assertThat(ok.value().note()).isEqualTo(ClaimData.Note.CLOSES_GAP);
		assertThat(ok.value().source()).isEqualTo("claims");
		var bad = ClaimRecordParser.parse("claims", JSON.readTree("""
				{"mbr_id":"SYN-T-1","code":"GSD","service_date":"2026-12-13","note":"other"}
				"""));
		assertThat(bad.rejectReason()).isEqualTo("invalid_field:note");
	}

	@Test
	void canonicalJsonIgnoresKeyOrderAndWhitespace() {
		assertThat(CanonicalJson.of(JSON.readTree("{\"b\":1, \"a\":{\"y\":[1,2],\"x\":null}}")))
			.isEqualTo(CanonicalJson.of(JSON.readTree("{\"a\":{\"x\":null,\"y\":[1,2]},\"b\":1}")))
			.isEqualTo("{\"a\":{\"x\":null,\"y\":[1,2]},\"b\":1}");
	}

}
