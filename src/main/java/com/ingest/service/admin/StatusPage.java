package com.ingest.service.admin;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.springframework.web.util.HtmlUtils;

/** Renders the status report as one small HTML page. Every value is HTML-escaped. */
final class StatusPage {

	private StatusPage() {
	}

	static String render(StatusReport r) {
		StringBuilder h = new StringBuilder(8192);
		h.append("""
				<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Ingest status</title>
				<meta name="viewport" content="width=device-width, initial-scale=1">
				<style>body{font:14px system-ui,sans-serif;margin:24px;color:#222}table{border-collapse:collapse;
				margin:8px 0 24px}th,td{border:1px solid #ccc;padding:4px 8px;text-align:left}th{background:#f3f3f3}
				.failed{color:#b00020}.muted{color:#777}</style></head><body><h1>Ingest status</h1>
				""");
		h.append("<p class=\"muted\">As of date ").append(e(r.asOfDate())).append(" · generated ")
			.append(e(r.generatedAt())).append(" UTC · members are shown by golden_id only</p>");

		var t = r.totals();
		h.append("<h2>Totals</h2><table>");
		row(h, "Source records", t.sourceRecords());
		row(h, "Golden records", t.goldenRecords());
		row(h, "Claims", t.claims());
		row(h, "Claims waiting for their member", t.claimsWaitingForMember());
		row(h, "Not contactable: consent revoked", t.notContactableRevoked());
		row(h, "Not contactable: deceased", t.notContactableDeceased());
		row(h, "Priority list", t.priorityList());
		h.append("</table>");

		table(h, "Ingest runs (latest " + StatusRepository.MAX_RUNS + ")",
				List.of("Started", "Kind", "Source", "Status", "Received", "Inserted", "Unchanged", "Merged",
						"Rejected", "Error", "Run"),
				r.runs(), run -> Arrays.asList(run.startedAt(), run.kind(), run.source(), run.status(), run.received(),
						run.inserted(), run.unchanged(), run.merged(), run.rejected(), run.errorCode(), run.runId()));
		table(h, "Rejects", List.of("Run", "Record index", "Reason"), r.rejects(),
				x -> Arrays.asList(x.runId(), x.recordIndex(), x.reason()));
		table(h, "Conflicting fields", List.of("Golden id", "Field", "Values"), r.conflicts(),
				c -> Arrays.asList(c.goldenId(), c.field(), String.join(" | ", c.values())));
		table(h, "Flags", List.of("Golden id", "Flag", "Other golden id"), r.flags(),
				f -> Arrays.asList(f.goldenId(), f.code(), f.otherGoldenId()));
		table(h, "Active merge overrides", List.of("Id", "Action", "Golden id A", "Golden id B", "Created"),
				r.overrides(), o -> Arrays.asList(o.id(), o.action(), o.goldenIdA(), o.goldenIdB(), o.createdAt()));
		return h.append("</body></html>").toString();
	}

	private static void row(StringBuilder h, String label, long value) {
		h.append("<tr><th>").append(e(label)).append("</th><td>").append(value).append("</td></tr>");
	}

	private static <T> void table(StringBuilder h, String title, List<String> headers, List<T> rows,
			Function<T, List<?>> cells) {
		h.append("<h2>").append(e(title)).append("</h2>");
		if (rows.isEmpty()) {
			h.append("<p class=\"muted\">None.</p>");
			return;
		}
		h.append("<table><tr>");
		headers.forEach(x -> h.append("<th>").append(e(x)).append("</th>"));
		h.append("</tr>");
		for (T row : rows) {
			h.append("<tr>");
			for (Object cell : cells.apply(row)) {
				String css = "failed".equals(cell) ? " class=\"failed\"" : "";
				h.append("<td").append(css).append('>').append(e(cell)).append("</td>");
			}
			h.append("</tr>");
		}
		h.append("</table>");
	}

	private static String e(Object value) {
		return value == null ? "" : HtmlUtils.htmlEscape(value.toString());
	}

}
