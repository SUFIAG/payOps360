package com.payops.kyc.application.port.output;

import com.payops.kyc.application.port.input.KycUseCase.Filter;
import com.payops.kyc.domain.KycEvent;
import com.payops.kyc.domain.KycProfile;
import com.payops.kyc.domain.KycStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface KycRepository {

    KycProfile insert(KycProfile profile);

    /** Optimistic: fails with a conflict when the version moved. */
    KycProfile update(KycProfile profile);

    Optional<KycProfile> find(long organizationId, long id);

    Optional<KycProfile> findByCustomer(long organizationId, String customerRef);

    PageResult<KycProfile> search(long organizationId, Filter filter, PageQuery page);

    void addEvent(long organizationId, long profileId, String type, KycStatus from, KycStatus to, String actor,
                  String note);

    List<KycEvent> events(long organizationId, long profileId);

    List<KycProfile> dueForExpiry(Instant now, int limit);

    List<KycProfile> staleScreening(Instant before, int limit);

    Optional<Long> organizationForEndpoint(UUID endpointId);

    Optional<Settings> settings(long organizationId);

    void saveSettings(long organizationId, UUID endpointId, String secretEncrypted);

    /** False when the event was already recorded. */
    boolean recordWebhookEvent(long organizationId, String eventId);

    record Settings(UUID endpointId, String secretEncrypted) {
    }
}
