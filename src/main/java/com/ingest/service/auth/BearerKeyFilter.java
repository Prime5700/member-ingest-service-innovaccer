package com.ingest.service.auth;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves "Authorization: Bearer <key>" to a TenantPrincipal. No header: the request
 * continues anonymously and the authorization rules decide. A bad key: 401 at once.
 * The key itself is never logged.
 */
public class BearerKeyFilter extends OncePerRequestFilter {

	private static final String PREFIX = "Bearer ";

	private final ApiKeyRepository keys;

	private final AuthenticationEntryPoint entryPoint;

	public BearerKeyFilter(ApiKeyRepository keys, AuthenticationEntryPoint entryPoint) {
		this.keys = keys;
		this.entryPoint = entryPoint;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String header = request.getHeader(HttpHeaders.AUTHORIZATION);
		if (header == null || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
			chain.doFilter(request, response);
			return;
		}
		String rawKey = header.substring(PREFIX.length()).trim();
		var principal = rawKey.isEmpty() ? null : keys.findActive(ApiKeyHasher.hash(rawKey)).orElse(null);
		if (principal == null) {
			SecurityContextHolder.clearContext();
			entryPoint.commence(request, response, new BadCredentialsException("invalid key"));
			return;
		}
		var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null,
				List.of(new SimpleGrantedAuthority(principal.role().authority())));
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(auth);
		SecurityContextHolder.setContext(context);
		org.slf4j.MDC.put(com.ingest.service.logging.LogContext.TENANT_ID, principal.tenantId().toString());
		chain.doFilter(request, response);
	}

}
