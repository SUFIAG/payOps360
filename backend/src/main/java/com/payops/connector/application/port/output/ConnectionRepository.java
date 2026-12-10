package com.payops.connector.application.port.output;

import com.payops.connector.domain.ProviderConnection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConnectionRepository {

    ProviderConnection insert(ProviderConnection connection);

    ProviderConnection update(ProviderConnection connection);

    Optional<ProviderConnection> findById(long organizationId, long id);

    /** Lookup by public endpoint id, regardless of tenant (callers run in the matching data scope). */
    Optional<ProviderConnection> findByEndpoint(UUID endpointId);

    Optional<ProviderConnection> findByProvider(long organizationId, long providerId);

    List<ProviderConnection> list(long organizationId);
}
