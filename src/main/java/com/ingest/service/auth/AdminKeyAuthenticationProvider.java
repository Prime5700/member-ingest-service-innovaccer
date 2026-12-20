package com.ingest.service.auth;

import java.util.List;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * HTTP Basic for /admin: the password is an API key, the username is ignored. Any valid
 * key authenticates; the admin role check happens in authorization, so a non-admin key
 * gets 403 rather than 401.
 */
public class AdminKeyAuthenticationProvider implements AuthenticationProvider {

	private final ApiKeyRepository keys;

	public AdminKeyAuthenticationProvider(ApiKeyRepository keys) {
		this.keys = keys;
	}

	@Override
	public Authentication authenticate(Authentication authentication) {
		Object credentials = authentication.getCredentials();
		String rawKey = credentials == null ? "" : credentials.toString();
		if (rawKey.isEmpty()) {
			throw new BadCredentialsException("missing key");
		}
		var principal = keys.findActive(ApiKeyHasher.hash(rawKey))
			.orElseThrow(() -> new BadCredentialsException("invalid key"));
		return UsernamePasswordAuthenticationToken.authenticated(principal, null,
				List.of(new SimpleGrantedAuthority(principal.role().authority())));
	}

	@Override
	public boolean supports(Class<?> authentication) {
		return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
	}

}
