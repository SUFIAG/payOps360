package com.payops.identity.adapter.input.scim;

/** A SCIM protocol error, rendered with the SCIM error schema (RFC 7644 section 3.12). */
class ScimException extends RuntimeException {

    private final int status;
    private final String scimType;

    ScimException(int status, String scimType, String detail) {
        super(detail);
        this.status = status;
        this.scimType = scimType;
    }

    static ScimException badRequest(String scimType, String detail) {
        return new ScimException(400, scimType, detail);
    }

    int status() {
        return status;
    }

    String scimType() {
        return scimType;
    }
}
