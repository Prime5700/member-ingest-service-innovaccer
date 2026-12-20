package com.ingest.service.merge;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rebuilds the golden records touched by a change, from stored source records and claims.
 * <p>
 * Auto-merge needs equal (last name, birth year, phone), so a person never spans two
 * blocks unless an override links them. The rebuild set is closed over: same mbr_id (any
 * source, for claims), same block, same current golden record, and override links. Within
 * that closed set a rebuild gives exactly what a full-tenant rebuild would.
 */
@Service
public class GoldenRebuildService {

	private final MergeRepository repository;

	private final GoldenRecordBuilder builder;

	public GoldenRebuildService(MergeRepository repository, @Value("${app.as-of-date}") String asOfDate) {
		this.repository = repository;
		this.builder = new GoldenRecordBuilder(LocalDate.parse(asOfDate));
	}

	/**
	 * merged: how many more source keys now share a golden record than before. Over any
	 * sequence of loads it sums to (source keys - golden records).
	 */
	public record Outcome(int goldenRecords, int merged) {
	}

	/** Must run inside a transaction that already holds the tenant lock. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Outcome rebuild(UUID tenantId, Set<String> mbrIds, Set<String> blockKeys) {
		Set<String> ids = new HashSet<>(mbrIds);
		Set<String> blocks = new HashSet<>(blockKeys);
		Set<UUID> goldens = new HashSet<>();
		List<MergeRepository.StoredVersion> rows;
		List<MergeOverride> overrides;
		while (true) {
			rows = repository.loadVersions(tenantId, ids, blocks, goldens);
			int before = ids.size() + blocks.size() + goldens.size();
			for (var row : rows) {
				ids.add(row.version().key().mbrId());
				blocks.add(row.blockKey());
				if (row.goldenId() != null) {
					goldens.add(row.goldenId());
				}
			}
			overrides = repository.loadOverrides(tenantId, ids);
			for (MergeOverride o : overrides) {
				ids.add(o.a().mbrId());
				ids.add(o.b().mbrId());
			}
			if (ids.size() + blocks.size() + goldens.size() == before) {
				break; // closed: nothing new can join
			}
		}
		if (rows.isEmpty()) {
			return new Outcome(0, 0); // e.g. claims for members that have not arrived yet
		}

		Set<SourceKey> keys = new HashSet<>();
		Set<SourceKey> keysBefore = new HashSet<>();
		for (var row : rows) {
			keys.add(row.version().key());
			if (row.goldenId() != null) {
				keysBefore.add(row.version().key());
			}
		}
		List<ClaimData> claims = repository.loadClaims(tenantId, ids);
		List<GoldenRecord> built = builder.build(tenantId,
				rows.stream().map(MergeRepository.StoredVersion::version).toList(), claims, overrides);
		repository.replaceGoldens(tenantId, goldens, built);

		int sharedBefore = keysBefore.size() - goldens.size();
		int sharedAfter = keys.size() - built.size();
		return new Outcome(built.size(), Math.max(0, sharedAfter - sharedBefore));
	}

	/** Rebuilds every golden record of a tenant, e.g. after a GoldenRecordBuilder change. */
	@Transactional
	public Outcome rebuildTenant(UUID tenantId) {
		repository.lockTenant(tenantId);
		return rebuild(tenantId, new HashSet<>(repository.allMbrIds(tenantId)), Set.of());
	}

	/** Re-applies overrides for these members now, e.g. after a reviewer adds one. */
	@Transactional
	public Outcome rebuildNow(UUID tenantId, Set<String> mbrIds) {
		repository.lockTenant(tenantId);
		return rebuild(tenantId, mbrIds, Set.of());
	}

}
