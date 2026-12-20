package com.ingest.service.merge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class MatchKeysTest {

	@Test
	void namesFoldCaseAccentsAndPunctuation() {
		assertThat(MatchKeys.name("  O'Neil-Smith ")).isEqualTo("oneilsmith");
		assertThat(MatchKeys.name("Engström")).isEqualTo("engstrom");
		assertThat(MatchKeys.name(null)).isEmpty();
	}

	@Test
	void nicknamesMapToOneCanonicalName() {
		assertThat(MatchKeys.firstName("Bill")).isEqualTo(MatchKeys.firstName("William"));
		assertThat(MatchKeys.firstName("Peggy")).isEqualTo(MatchKeys.firstName("Margaret"));
		assertThat(MatchKeys.firstName("Alex")).isEqualTo(MatchKeys.firstName("Alejandro"));
		assertThat(MatchKeys.firstName("Hiroshi")).isNotEqualTo(MatchKeys.firstName("Kenji"));
	}

	@Test
	void phonesKeepTenDigits() {
		assertThat(MatchKeys.phone("(404) 555-0169")).isEqualTo("4045550169");
		assertThat(MatchKeys.phone("+1 404.555.0169")).isEqualTo("4045550169");
		assertThat(MatchKeys.isValidPhone("555-0169")).isFalse();
	}

	@Test
	void careManagerKeyFoldsAccentsForSearch() {
		assertThat(MatchKeys.careManager(" Engström  K. ")).isEqualTo("engstrom k.");
		assertThat(MatchKeys.careManager("  ")).isNull();
	}

	@Test
	void blockKeyIsAHashNotReadableText() {
		String key = MatchKeys.blockKey(M.m("SYN-T-1").data());
		assertThat(key).hasSize(64).doesNotContain("lopez").doesNotContain("4045550100");
	}

	@Test
	void goldenIdsAreRfc4122Version5() {
		// Published test vector: UUIDv5(DNS namespace, "www.example.com").
		UUID dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
		assertThat(GoldenIds.v5(dns, "www.example.com")).hasToString("2ed6657d-e927-568b-95e1-2665a8aea6a2");
	}

	@Test
	void goldenIdsDependOnTenantAndAnchor() {
		UUID t1 = UUID.randomUUID();
		UUID t2 = UUID.randomUUID();
		SourceKey k = new SourceKey("export", "SYN-T-1");
		assertThat(GoldenIds.of(t1, k)).isEqualTo(GoldenIds.of(t1, k)).isNotEqualTo(GoldenIds.of(t2, k));
	}

}
