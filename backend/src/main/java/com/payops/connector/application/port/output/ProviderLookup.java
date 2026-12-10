package com.payops.connector.application.port.output;

import java.util.Optional;

/** Read access to the tenant's provider catalogue. */
public interface ProviderLookup {

    Optional<ProviderRef> byCode(long organizationId, String code);

    Optional<ProviderRef> byId(long organizationId, long id);

    record ProviderRef(long id, String code, String name, boolean active) {
    }
}
