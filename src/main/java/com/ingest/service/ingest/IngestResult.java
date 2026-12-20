package com.ingest.service.ingest;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Counts for one ingest request. received = inserted + unchanged + rejected for members.
 * <ul>
 * <li>inserted: new source records (a new mbr_id or new content for one).</li>
 * <li>unchanged: content already stored (a later snapshot only raises snapshot_date).</li>
 * <li>merged: members - how many more source records now share a golden record with
 * another; claims - duplicates combined into a claim already stored.</li>
 * <li>rejected: invalid records, listed in rejects with a PHI-free reason.</li>
 * </ul>
 */
public record IngestResult(@JsonProperty("run_id") UUID runId, int received, int inserted, int unchanged,
		int merged, int rejected) {
}
