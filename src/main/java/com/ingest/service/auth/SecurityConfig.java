package com.ingest.service.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

/**
 * Two chains: /admin/** uses HTTP Basic with the admin key as password; everything else
 * uses Bearer keys. Both are stateless and answer 401/403 with problem+json.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

	@Bean
	AuthenticationProvider adminKeyAuthenticationProvider(ApiKeyRepository keys) {
		return new AdminKeyAuthenticationProvider(keys);
	}

	@Bean
	@Order(1)
	SecurityFilterChain adminChain(HttpSecurity http, AuthenticationProvider adminKeyAuthenticationProvider)
			throws Exception {
		var entryPoint = ProblemResponses.unauthorized("Basic realm=\"admin\"");
		return http.securityMatcher("/admin/**")
			.csrf(csrf -> csrf.disable())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authenticationProvider(adminKeyAuthenticationProvider)
			.httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
			.exceptionHandling(e -> e.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(ProblemResponses.forbidden()))
			.authorizeHttpRequests(a -> a.anyRequest().hasRole(Role.ADMIN.name()))
			.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain apiChain(HttpSecurity http, ApiKeyRepository keys) throws Exception {
		var entryPoint = ProblemResponses.unauthorized("Bearer");
		return http.csrf(csrf -> csrf.disable())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.httpBasic(basic -> basic.disable())
			.formLogin(form -> form.disable())
			.addFilterBefore(new BearerKeyFilter(keys, entryPoint), BasicAuthenticationFilter.class)
			.exceptionHandling(e -> e.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(ProblemResponses.forbidden()))
			.authorizeHttpRequests(a -> a
				.requestMatchers("/", "/index.html", "/favicon.ico", "/healthz", "/readyz", "/error").permitAll()
				.requestMatchers("/v1/ingest/**").hasRole(Role.INGEST.name())
				.requestMatchers("/v1/members/**", "/v1/outreach/**").hasRole(Role.READER.name())
				.anyRequest().authenticated())
			.build();
	}

}
