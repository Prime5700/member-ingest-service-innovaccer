package com.ingest.service.ingest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ingest.service.auth.TenantPrincipal;
import com.ingest.service.error.ApiProblemException;

/**
 * Takes the export files exactly as they are. The tenant comes only from the API key;
 * the source comes from ?source= (a feed name, never member data).
 */
@RestController
@RequestMapping("/v1/ingest")
public class IngestController {

	private final IngestService service;

	private final long maxBodyBytes;

	public IngestController(IngestService service, @Value("${app.ingest.max-body-bytes}") long maxBodyBytes) {
		this.service = service;
		this.maxBodyBytes = maxBodyBytes;
	}

	@PostMapping("/members")
	public IngestResult members(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestParam(name = "source", required = false) String source,
			@RequestBody(required = false) byte[] body) {
		return service.ingestMembers(principal.tenantId(), source, checkSize(body));
	}

	@PostMapping("/claims")
	public IngestResult claims(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestParam(name = "source", required = false) String source,
			@RequestBody(required = false) byte[] body) {
		return service.ingestClaims(principal.tenantId(), source, checkSize(body));
	}

	private byte[] checkSize(byte[] body) {
		if (body != null && body.length > maxBodyBytes) {
			throw new ApiProblemException(HttpStatus.CONTENT_TOO_LARGE, "body_too_large",
					"The body is larger than this service accepts in one request.");
		}
		return body;
	}

}
