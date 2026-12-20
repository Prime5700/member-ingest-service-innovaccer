package com.ingest.service.merge;

import static com.ingest.service.merge.RecordParsing.MAX_ID_LENGTH;

import tools.jackson.databind.JsonNode;

/** Validates one claim record. The claim's source comes from the request, not the record. */
public final class ClaimRecordParser {

	private ClaimRecordParser() {
	}

	public static ParsedRecord<ClaimData> parse(String source, JsonNode record) {
		if (record == null || !record.isObject()) {
			return new ParsedRecord<>(null, "invalid_record:record");
		}
		try {
			String mbrId = RecordParsing.requiredText(record, "mbr_id", MAX_ID_LENGTH);
			String code = RecordParsing.requiredText(record, "code", MAX_ID_LENGTH);
			var serviceDate = RecordParsing.requiredDate(record, "service_date");
			var receivedDate = RecordParsing.optionalDate(record, "received_date");
			String noteText = RecordParsing.requiredText(record, "note", 20);
			ClaimData.Note note = ClaimData.Note.parse(noteText)
				.orElseThrow(() -> new RecordParsing.Reject("invalid_field", "note"));
			return new ParsedRecord<>(new ClaimData(source, mbrId, code, serviceDate, receivedDate, note), null);
		}
		catch (RecordParsing.Reject ex) {
			return new ParsedRecord<>(null, ex.getMessage());
		}
	}

}
