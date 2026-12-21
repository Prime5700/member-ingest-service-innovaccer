package com.ingest.service.admin;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.ingest.service.auth.TenantPrincipal;

/**
 * GET /admin/status for the admin key's own tenant. Browsers (Accept: text/html) get a
 * plain server-rendered page with no scripts; everything else gets JSON.
 */
// ResponseEntity<?> hides the JSON type from AOT; register it for the native image.
@RegisterReflectionForBinding(StatusReport.class)
@RestController
public class StatusController {

	private static final String CSP = "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; "
			+ "form-action 'none'; frame-ancestors 'none'";

	private final StatusRepository repository;

	private final LocalDate asOfDate;

	public StatusController(StatusRepository repository, @Value("${app.as-of-date}") String asOfDate) {
		this.repository = repository;
		this.asOfDate = LocalDate.parse(asOfDate);
	}

	@GetMapping("/admin/status")
	public ResponseEntity<?> status(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestHeader(name = HttpHeaders.ACCEPT, required = false) String accept) {
		var tenant = principal.tenantId();
		List<StatusReport.Run> runs = repository.runs(tenant);
		var report = new StatusReport(asOfDate, OffsetDateTime.now(ZoneOffset.UTC), repository.totals(tenant), runs,
				repository.rejects(tenant, runs.stream().map(StatusReport.Run::runId).toList()),
				repository.conflicts(tenant), repository.flags(tenant), repository.overrides(tenant));
		var ok = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store");
		if (accept != null && accept.contains(MediaType.TEXT_HTML_VALUE)) {
			return ok.header("Content-Security-Policy", CSP)
				.contentType(new MediaType(MediaType.TEXT_HTML, java.nio.charset.StandardCharsets.UTF_8))
				.body(StatusPage.render(report));
		}
		return ok.contentType(MediaType.APPLICATION_JSON).body(report);
	}

}
