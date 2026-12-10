package com.payops.identity.adapter.input.security;

/**
 * Security principal of a request authenticated with an organisation's SCIM token. Holds the
 * authority {@value #AUTHORITY} only, so it can reach nothing outside {@code /scim/v2/**}.
 */
public record ScimPrincipal(long organizationId, long tokenId) {

    public static final String AUTHORITY = "SCIM_PROVISIONING";
}
