package com.ingest.service.logging;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Outermost filter: gives each request an id (the caller's X-Request-Id if it is a plain
 * token, else a new UUID), echoes it in the response, and logs one line per request.
 * The line has method, path, status and time only: no query string, headers or body. The
 * only path parameter in this API is the opaque golden_id. Health checks are not logged.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

	public static final String HEADER = "X-Request-Id";

	private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

	private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String incoming = request.getHeader(HEADER);
		String requestId = incoming != null && SAFE_ID.matcher(incoming).matches() ? incoming
				: UUID.randomUUID().toString();
		MDC.put(LogContext.REQUEST_ID, requestId);
		response.setHeader(HEADER, requestId);
		long start = System.nanoTime();
		try {
			chain.doFilter(request, response);
		}
		finally {
			String path = request.getRequestURI();
			if (!path.equals("/healthz") && !path.equals("/readyz")) {
				log.info("HTTP {} {} -> {} in {} ms", request.getMethod(), path, response.getStatus(),
						(System.nanoTime() - start) / 1_000_000);
			}
			MDC.clear();
		}
	}

}
