package com.ingest.service.ingest;

import java.util.Locale;

public enum IngestKind {

	MEMBERS, CLAIMS;

	public String dbValue() {
		return name().toLowerCase(Locale.ROOT);
	}

}
