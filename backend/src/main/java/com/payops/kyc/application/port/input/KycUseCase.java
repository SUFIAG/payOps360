package com.payops.kyc.application.port.input;

import com.payops.kyc.domain.KycEvent;
import com.payops.kyc.domain.KycProfile;
import com.payops.kyc.domain.KycStatus;
import com.payops.kyc.domain.PartyType;
import com.payops.kyc.domain.RiskLevel;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.LocalDate;
import java.util.List;

public interface KycUseCase {

    /** Creates the profile, or updates its details when the customer reference exists. Screens it either way. */
    KycProfile upsert(Actor actor, ProfileCommand command, RequestContext context);

    KycProfile get(long organizationId, long id);

    KycProfile byCustomer(long organizationId, String customerRef);

    List<KycEvent> events(long organizationId, long id);

    PageResult<KycProfile> search(long organizationId, Filter filter, PageQuery page);

    /** VERIFY or REJECT. A HIGH-risk verification needs a person other than the creator and a note. */
    KycProfile decide(Actor actor, long id, boolean verify, String note, RequestContext context);

    KycProfile rescreen(Actor actor, long id, RequestContext context);

    /** Creates or rotates the vendor webhook endpoint. The secret is returned only here. */
    WebhookSettings rotateWebhook(Actor actor, RequestContext context);

    WebhookSettings webhook(long organizationId);

    record ProfileCommand(String customerRef, PartyType partyType, String fullName, String country,
                          LocalDate dateOfBirth, String registrationNo) {
    }

    record Filter(KycStatus status, RiskLevel risk, String query) {
    }

    /** {@code secret} is null except right after a rotation. */
    record WebhookSettings(boolean configured, String endpointId, String path, String secret) {
    }
}
