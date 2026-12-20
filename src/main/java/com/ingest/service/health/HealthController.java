package com.ingest.service.health;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.PreDestroy;

@RestController
public class HealthController {

	private static final Logger log = LoggerFactory.getLogger(HealthController.class);

	private final JdbcClient jdbc;

	private final Duration timeout;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	public HealthController(JdbcClient jdbc, @Value("${app.readyz-timeout-seconds:3}") long timeoutSeconds) {
		this.jdbc = jdbc;
		this.timeout = Duration.ofSeconds(timeoutSeconds);
	}

	/** Liveness: never touches the database, so a sleeping Neon cannot fail it. */
	@GetMapping("/healthz")
	public Map<String, String> healthz() {
		return Map.of("status", "UP");
	}

	/**
	 * Readiness: SELECT 1 with a short deadline. If Neon is waking up this returns 503
	 * quickly while the connection attempt carries on and wakes it.
	 */
	@GetMapping("/readyz")
	public ResponseEntity<Map<String, String>> readyz() {
		var probe = CompletableFuture.supplyAsync(
				() -> jdbc.sql("SELECT 1").query(Integer.class).single(), executor);
		try {
			probe.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
			return ResponseEntity.ok(Map.of("status", "UP", "database", "UP"));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		catch (Exception ex) {
			Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
			log.warn("readyz: database check failed ({})", cause.getClass().getSimpleName());
		}
		return ResponseEntity.status(503).body(Map.of("status", "DOWN", "database", "DOWN"));
	}

	@PreDestroy
	void shutdown() {
		executor.shutdownNow();
	}

}
