package com.ingest.service.merge;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Synthetic member builder for unit tests. All values are made up. */
final class M {

	String mbrId;

	String first = "Ana";

	String last = "Lopez";

	int birthYear = 1950;

	String phone = "(404) 555-0100";

	String careManager = "Huang J.";

	Integer riskTier = 2;

	List<String> gaps = List.of("GSD");

	String lastContactAt = "2026-10-01T10:00:00Z";

	String outcome = "reached";

	Consent consent = Consent.GRANTED;

	String deceased;

	private M(String mbrId) {
		this.mbrId = mbrId;
	}

	static M m(String mbrId) {
		return new M(mbrId);
	}

	M first(String v) { first = v; return this; }

	M last(String v) { last = v; return this; }

	M birth(int v) { birthYear = v; return this; }

	M phone(String v) { phone = v; return this; }

	M cm(String v) { careManager = v; return this; }

	M tier(Integer v) { riskTier = v; return this; }

	M gaps(String... v) { gaps = List.of(v); return this; }

	M contact(String v) { lastContactAt = v; return this; }

	M consent(Consent v) { consent = v; return this; }

	M deceased(String v) { deceased = v; return this; }

	MemberData data() {
		return new MemberData(mbrId, first, last, "F", birthYear, "en", phone, careManager, riskTier, gaps,
				lastContactAt == null ? null : OffsetDateTime.parse(lastContactAt), outcome, consent,
				deceased == null ? null : LocalDate.parse(deceased));
	}

	SourceVersion v() {
		return v("export", "2026-12-11");
	}

	SourceVersion v(String source, String snapshot) {
		MemberData d = data();
		return new SourceVersion(new SourceKey(source, mbrId), MatchKeys.sha256Hex(d.toString()),
				LocalDate.parse(snapshot), d);
	}

	static ClaimData claim(String mbrId, String code, String serviceDate, ClaimData.Note note) {
		return new ClaimData("claims", mbrId, code, LocalDate.parse(serviceDate), null, note);
	}

}
