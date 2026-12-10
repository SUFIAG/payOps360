package com.payops.identity.application.service;

/**
 * @param publicBaseUrl           origin of the web console; the OIDC redirect URI is
 *                                {@code publicBaseUrl + "/sso/callback"}. The console proxies
 *                                {@code /api/v1}, so the SAML endpoints live on the same origin.
 * @param allowInsecureLocalhost  accept http issuers on loopback hosts (dev and test profiles only)
 */
public record SsoSettings(String publicBaseUrl, boolean allowInsecureLocalhost) {

    static final String SAML_PATH = "/api/v1/auth/sso/saml";

    public String redirectUri() {
        return base() + "/sso/callback";
    }

    /** The SAML service provider entity ID (also the metadata URL, as is customary). */
    public String samlEntityId() {
        return samlMetadataUrl();
    }

    public String samlMetadataUrl() {
        return base() + SAML_PATH + "/metadata";
    }

    /** Assertion Consumer Service, HTTP-POST binding. */
    public String samlAcsUrl() {
        return base() + SAML_PATH + "/acs";
    }

    /** Neutral console page for a sign-on start whose e-mail domain has no single sign-on. */
    public String continueUrl() {
        return base() + "/sso/continue";
    }

    private String base() {
        return publicBaseUrl.endsWith("/") ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
    }
}
