package com.ingest.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BootstrapKeysTest {

	private static final String KEY = "k".repeat(BootstrapKeys.MIN_KEY_LENGTH);

	@Test
	void parsesEntriesAndNormalisesTenant() {
		var entries = BootstrapKeys.parse(" Acme:reader:" + KEY + " ; acme:ADMIN:" + KEY + "x;");
		assertThat(entries).hasSize(2);
		assertThat(entries.get(0).tenant()).isEqualTo("acme");
		assertThat(entries.get(0).role()).isEqualTo(Role.READER);
		assertThat(entries.get(1).role()).isEqualTo(Role.ADMIN);
	}

	@Test
	void blankMeansNoEntries() {
		assertThat(BootstrapKeys.parse("")).isEmpty();
		assertThat(BootstrapKeys.parse(null)).isEmpty();
	}

	@Test
	void errorsNeverContainTheKey() {
		String shortKey = "short-secret-value";
		assertThatThrownBy(() -> BootstrapKeys.parse("acme:reader:" + shortKey))
			.hasMessageContaining("entry 1").hasMessageNotContaining(shortKey);
		assertThatThrownBy(() -> BootstrapKeys.parse("acme:owner:" + KEY))
			.hasMessageContaining("unknown role").hasMessageNotContaining(KEY);
		assertThatThrownBy(() -> BootstrapKeys.parse("acme-" + KEY))
			.hasMessageNotContaining(KEY);
	}

	@Test
	void toStringMasksKey() {
		assertThat(BootstrapKeys.parse("acme:reader:" + KEY).get(0).toString()).doesNotContain(KEY);
	}

	@Test
	void hashIsStableSha256Hex() {
		assertThat(ApiKeyHasher.hash("abc"))
			.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

}
