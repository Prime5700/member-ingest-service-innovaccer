package com.ingest.service.merge;

/** Either a parsed value or a PHI-free reject reason ("code:field"). */
public record ParsedRecord<T>(T value, String rejectReason) {

	public boolean rejected() {
		return rejectReason != null;
	}

}
