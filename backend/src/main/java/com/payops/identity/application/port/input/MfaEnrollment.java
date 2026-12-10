package com.payops.identity.application.port.input;

/**
 * Secret shown once to the user so an authenticator app can be configured.
 */
public record MfaEnrollment(String secret, String otpauthUri, boolean emailCodeRequired) {

    public MfaEnrollment(String secret, String otpauthUri) {
        this(secret, otpauthUri, false);
    }
}
