package com.ingest.service;

import static com.ingest.service.HttpTestSupport.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Own container, stopped partway through, so other contexts are unaffected. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "spring.datasource.hikari.connection-timeout=2000", "app.readyz-timeout-seconds=3" })
@DirtiesContext
class ReadyzDbDownIT {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@LocalServerPort
	int port;

	@Test
	void readyzIs503WhenDatabaseIsDownWhileHealthzStays200() throws Exception {
		assertThat(get(port, "/readyz").statusCode()).isEqualTo(200);

		postgres.stop();

		HttpResponse<String> ready = get(port, "/readyz");
		assertThat(ready.statusCode()).isEqualTo(503);
		assertThat(ready.body()).contains("\"database\":\"DOWN\"").doesNotContain("jdbc:").doesNotContain("Exception");

		assertThat(get(port, "/healthz").statusCode()).isEqualTo(200);
	}

}
