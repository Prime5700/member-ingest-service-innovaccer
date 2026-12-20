package com.ingest.service.merge;

import java.util.Locale;

/** Why the source records of a golden record were grouped. Stored per source record. */
public enum MatchReason {

	/** Only one source record. */
	SINGLE,
	/** Same normalised first name, last name, birth year and phone. */
	EXACT,
	/** As EXACT, but at least one first name matched through the nickname map. */
	NICKNAME,
	/** At least one link came from a reviewer's merge override. */
	OVERRIDE;

	public String dbValue() {
		return name().toLowerCase(Locale.ROOT);
	}

}
