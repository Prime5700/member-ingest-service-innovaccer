package com.ingest.service.member;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ingest.service.auth.TenantPrincipal;

/** Reader endpoints. Member ids, names and care managers travel in bodies, never URLs. */
@RestController
@RequestMapping("/v1/members")
public class MemberController {

	private final MemberService service;

	public MemberController(MemberService service) {
		this.service = service;
	}

	@PostMapping("/lookup")
	public MemberView lookup(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestBody(required = false) MemberRequests.Lookup body) {
		return service.lookup(principal.tenantId(), body);
	}

	/** The path holds only the opaque internal id. */
	@GetMapping("/{goldenId}")
	public MemberView get(@AuthenticationPrincipal TenantPrincipal principal, @PathVariable String goldenId) {
		return service.get(principal.tenantId(), goldenId);
	}

	@PostMapping("/search")
	public MemberRequests.SearchPage search(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestBody(required = false) MemberRequests.Search body) {
		return service.search(principal.tenantId(), body);
	}

}
