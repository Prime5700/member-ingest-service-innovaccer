package com.ingest.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/** Small JDK HttpClient wrapper so the tests call the real embedded server over HTTP. */
final class HttpTestSupport {

	private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private HttpTestSupport() {
	}

	static HttpResponse<String> get(int port, String path) throws IOException, InterruptedException {
		return send(request(port, path).GET().build());
	}

	static HttpResponse<String> getWithAuth(int port, String path, String authorization)
			throws IOException, InterruptedException {
		return send(request(port, path).header("Authorization", authorization).GET().build());
	}

	static HttpResponse<String> post(int port, String path, String authorization, byte[] body)
			throws IOException, InterruptedException {
		var builder = request(port, path).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofByteArray(body));
		if (authorization != null) {
			builder.header("Authorization", authorization);
		}
		return send(builder.build());
	}

	static String bearer(String key) {
		return "Bearer " + key;
	}

	static String basic(String user, String password) {
		return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
	}

	private static HttpRequest.Builder request(int port, String path) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30));
	}

	private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
		return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
	}

}
