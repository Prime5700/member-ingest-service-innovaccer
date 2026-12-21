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

	private final TodaysListService todays;

	public OutreachController(OutreachService service, TodaysListService todays) {
		this.service = service;
		this.todays = todays;
	}

	/** Body is optional: {"care_manager": "...", "limit": 50}. */
	@PostMapping("/priority")
	public PriorityList priority(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestBody(required = false) PriorityList.Request body) {
		return service.priority(principal.tenantId(), body);
	}

	/** Top 20 per care manager. Body is optional: {"care_manager": "..."}. */
	@PostMapping("/todays-20")
	public TodaysList todays20(@AuthenticationPrincipal TenantPrincipal principal,
			@RequestBody(required = false) TodaysList.Request body) {
		return todays.todays(principal.tenantId(), body == null ? null : body.careManager());
	}

}
