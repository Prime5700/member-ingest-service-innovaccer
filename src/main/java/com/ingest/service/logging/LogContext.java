package com.ingest.service.logging;

/**
 * MDC keys. With LOG_FORMAT=ecs each becomes a JSON field on every log line written while
 * it is set. Only opaque ids go here: never names, phones or member ids.
 */
public final class LogContext {

	public static final String REQUEST_ID = "request_id";

	public static final String TENANT_ID = "tenant_id";

	public static final String RUN_ID = "run_id";

	private LogContext() {
	}

}
