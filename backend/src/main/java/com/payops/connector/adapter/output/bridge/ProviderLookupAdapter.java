package com.payops.connector.adapter.output.bridge;

import com.payops.connector.application.port.output.ProviderLookup;
import com.payops.provider.application.port.input.ProviderCatalogUseCase;
import com.payops.provider.application.port.input.ProviderView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
class ProviderLookupAdapter implements ProviderLookup {

    private final ProviderCatalogUseCase catalog;

    @Override
    public Optional<ProviderRef> byCode(long organizationId, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return catalog.findByCode(organizationId, code).map(ProviderLookupAdapter::toRef);
    }

    @Override
    public Optional<ProviderRef> byId(long organizationId, long id) {
        return catalog.findById(organizationId, id).map(ProviderLookupAdapter::toRef);
    }

    private static ProviderRef toRef(ProviderView view) {
        return new ProviderRef(view.id(), view.code(), view.name(), view.active());
    }
}
