package com.ingest.service;

import static com.ingest.service.IngestTestSupport.JSON;
import static com.ingest.service.IngestTestSupport.dataFile;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.IngestTestSupport.Tenant;
import com.ingest.service.auth.ApiKeyRepository;

import tools.jackson.databind.JsonNode;

/** LOG_FORMAT=ecs: one JSON object per line, carrying request, tenant and run ids. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { TestKeys.BOOTSTRAP, "LOG_FORMAT=ecs" })
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class StructuredLogsIT {

	private static final HttpClient CLIENT = HttpClient.newHttpClient();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	private HttpResponse<String> ingest(Tenant t, String requestId) throws Exception {
		var request = HttpRequest.newBuilder(URI.create(
				"http://localhost:" + port + "/v1/ingest/members?source=export"))
			.header("Authorization", "Bearer " + t.ingestKey())
			.header("Content-Type", "application/json")
			.header("X-Request-Id", requestId)
			.POST(HttpRequest.BodyPublishers.ofByteArray(dataFile("members_page_2.json")))
			.build();
		return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private static List<JsonNode> jsonLinesContaining(CapturedOutput output, String text) {
		List<JsonNode> lines = new ArrayList<>();
		for (String line : output.getOut().split("\\R")) {
			if (line.contains(text)) {
				lines.add(JSON.readTree(line));
			}
		}
		return lines;
	}

	@Test
	void ingestLogLinesAreJsonWithRequestTenantAndRunIds(CapturedOutput output) throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		HttpResponse<String> r = ingest(t, "test-req-123");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.headers().firstValue("X-Request-Id")).hasValue("test-req-123");
		String runId = JSON.readTree(r.body()).get("run_id").asString();

		List<JsonNode> summary = jsonLinesContaining(output, "Ingest run " + runId);
		assertThat(summary).hasSize(1);
		JsonNode line = summary.get(0);
		assertThat(line.get("request_id").asString()).isEqualTo("test-req-123");
		assertThat(line.get("tenant_id").asString()).isEqualTo(t.id().toString());
		assertThat(line.get("run_id").asString()).isEqualTo(runId);
		assertThat(line.get("log").get("level").asString()).isEqualTo("INFO");

		List<JsonNode> access = jsonLinesContaining(output, "HTTP POST /v1/ingest/members");
		assertThat(access).isNotEmpty();
		JsonNode accessLine = access.get(access.size() - 1);
		assertThat(accessLine.get("request_id").asString()).isEqualTo("test-req-123");
		// The request line has method, path, status and time only: no query string.
		assertThat(accessLine.get("message").asString()).matches("HTTP POST /v1/ingest/members -> 200 in \\d+ ms");

		assertThat(output.getAll()).doesNotContain("SYN-M-").doesNotContain("Lindgren")
			.doesNotContain("555-0").doesNotContain(t.ingestKey());
	}

	@Test
	void unsafeRequestIdsAreReplaced(CapturedOutput output) throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		HttpResponse<String> r = ingest(t, "<script>alert(1)</script>");
		assertThat(r.headers().firstValue("X-Request-Id")).hasValueSatisfying(
				id -> assertThat(id).matches("[0-9a-f-]{36}"));
		assertThat(output.getAll()).doesNotContain("<script>");
	}

}
