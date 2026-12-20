package com.ingest.service.merge;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * At startup, rebuilds golden records written by an older GoldenRecordBuilder. Source
 * records are the truth, so this is always safe. A failure is logged and does not stop
 * the app: the next start (or the next ingest touching those records) tries again.
 */
@Component
public class GoldenBackfill implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(GoldenBackfill.class);

	private final MergeRepository repository;

	private final GoldenRebuildService rebuilder;

	public GoldenBackfill(MergeRepository repository, GoldenRebuildService rebuilder) {
		this.repository = repository;
		this.rebuilder = rebuilder;
	}

	@Override
	public void run(ApplicationArguments args) {
		try {
			for (UUID tenant : repository.tenantsWithStaleGoldens(GoldenRecordBuilder.VERSION)) {
				var outcome = rebuilder.rebuildTenant(tenant);
				log.info("Rebuilt {} golden records for tenant {} to builder version {}", outcome.goldenRecords(),
						tenant, GoldenRecordBuilder.VERSION);
			}
		}
		catch (RuntimeException ex) {
			log.warn("Golden record backfill did not finish: {}", ex.getClass().getSimpleName());
		}
	}

}
