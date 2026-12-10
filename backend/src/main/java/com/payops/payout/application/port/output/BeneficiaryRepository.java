package com.payops.payout.application.port.output;

import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.util.Optional;

public interface BeneficiaryRepository {

    Beneficiary insert(Beneficiary beneficiary);

    /** Optimistic: fails when the version changed. */
    Beneficiary update(Beneficiary beneficiary);

    Optional<Beneficiary> findById(long organizationId, long id);

    Optional<Beneficiary> findActiveByIban(long organizationId, String iban);

    PageResult<Beneficiary> search(long organizationId, String query, BeneficiaryScreeningStatus status,
                                   boolean includeArchived, PageQuery page);

    long countPendingReview(long organizationId);
}
