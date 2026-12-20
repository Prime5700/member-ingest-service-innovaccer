package com.ingest.service.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Ensures the keys in BOOTSTRAP_KEYS exist. Stores hashes only; safe to run on every start. */
@Component
public class ApiKeyBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(ApiKeyBootstrap.class);

	private final ApiKeyRepository repository;

	private final String bootstrapKeys;

	public ApiKeyBootstrap(ApiKeyRepository repository, @Value("${app.bootstrap-keys:}") String bootstrapKeys) {
		this.repository = repository;
		this.bootstrapKeys = bootstrapKeys;
	}

	@Override
	public void run(ApplicationArguments args) {
		var entries = BootstrapKeys.parse(bootstrapKeys);
		for (var entry : entries) {
			repository.ensureKey(entry.tenant(), entry.role(), ApiKeyHasher.hash(entry.rawKey()));
		}
		log.info("API key bootstrap done: {} entries", entries.size());
	}

}
