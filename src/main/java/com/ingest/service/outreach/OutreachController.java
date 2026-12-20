package com.ingest.service.outreach;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ingest.service.auth.TenantPrincipal;

@RestController
@RequestMapping("/v1/outreach")
public class OutreachController {

	private final OutreachService service;

	public OutreachController(OutreachService service) {
		this.service = service;
	}

	/** Body is optional: {"care_manager": "...", "limit": 50}. */
	@PostMapping("/priority")
	public PriorityList priority(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestBody(required = false) PriorityList.Request body) {
		return service.priority(principal.tenantId(), body);
	}

}
