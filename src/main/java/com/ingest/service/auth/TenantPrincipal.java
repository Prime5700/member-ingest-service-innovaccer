package com.ingest.service.auth;

import java.util.UUID;

/**
 * The caller, as resolved from its API key. The tenant comes only from here, never
 * from a request body or header.
 */
public record TenantPrincipal(UUID tenantId, Role role) {
}
