package com.ingest.service.merge;

import static com.ingest.service.merge.RecordParsing.MAX_ID_LENGTH;
import static com.ingest.service.merge.RecordParsing.MAX_TEXT_LENGTH;

import tools.jackson.databind.JsonNode;

/**
 * Validates one member record. Matching needs mbr_id, both names, birth_year and a phone;
 * a do-not-contact decision needs a known consent value, so a missing or unknown value is
 * rejected rather than guessed.
 */
public final class MemberRecordParser {

	private MemberRecordParser() {
	}

	public static ParsedRecord<MemberData> parse(JsonNode record) {
		if (record == null || !record.isObject()) {
			return new ParsedRecord<>(null, "invalid_record:record");
		}
		try {
			String mbrId = RecordParsing.requiredText(record, "mbr_id", MAX_ID_LENGTH);
			String first = RecordParsing.requiredText(record, "first_name", MAX_TEXT_LENGTH);
			String last = RecordParsing.requiredText(record, "last_name", MAX_TEXT_LENGTH);
			if (MatchKeys.name(first).isEmpty()) {
				throw new RecordParsing.Reject("invalid_field", "first_name");
			}
			if (MatchKeys.name(last).isEmpty()) {
				throw new RecordParsing.Reject("invalid_field", "last_name");
			}
			int birthYear = RecordParsing.requiredInt(record, "birth_year", 1880, 2100);
			String phone = RecordParsing.requiredText(record, "phone", 40);
			if (!MatchKeys.isValidPhone(phone)) {
				throw new RecordParsing.Reject("invalid_field", "phone");
			}
			String consentText = RecordParsing.requiredText(record, "outreach_consent", 20);
			Consent consent = Consent.parse(consentText)
				.orElseThrow(() -> new RecordParsing.Reject("invalid_field", "outreach_consent"));
			MemberData data = new MemberData(mbrId, first, last,
					RecordParsing.optionalText(record, "sex", 20), birthYear,
					RecordParsing.optionalText(record, "preferred_language", 20), phone,
					RecordParsing.optionalText(record, "care_manager", MAX_TEXT_LENGTH),
					RecordParsing.optionalInt(record, "risk_tier", 0, 99),
					RecordParsing.stringList(record, "open_gaps"),
					RecordParsing.optionalOffsetDateTime(record, "last_contact_at"),
					RecordParsing.optionalText(record, "last_contact_outcome", 50), consent,
					RecordParsing.optionalDate(record, "deceased_date"));
			return new ParsedRecord<>(data, null);
		}
		catch (RecordParsing.Reject ex) {
			return new ParsedRecord<>(null, ex.getMessage());
		}
	}

}
