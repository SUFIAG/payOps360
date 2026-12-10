package com.payops.payout.application.port.input;

import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

/** Payout beneficiaries: IBAN-validated, sanctions-screened payees of a tenant. */
public interface BeneficiaryUseCase {

    PageResult<Beneficiary> search(long organizationId, String query, BeneficiaryScreeningStatus status,
                                   boolean includeArchived, PageQuery page);

    Beneficiary get(long organizationId, long id);

    /** Validates the IBAN, screens the name and country, audits BENEFICIARY_CHANGED. */
    Beneficiary create(Actor actor, BeneficiaryCommand command, RequestContext context);

    /** The IBAN cannot change. A changed name or country is screened again. */
    Beneficiary update(Actor actor, long id, BeneficiaryCommand command, RequestContext context);

    Beneficiary archive(Actor actor, long id, RequestContext context);

    /** Screens again, e.g. after the sanctions lists were loaded or refreshed. */
    Beneficiary rescreen(Actor actor, long id, RequestContext context);

    /** Compliance decision on a potential match: confirmed blocks payouts, otherwise it is cleared. */
    Beneficiary review(Actor actor, long id, boolean confirmedMatch, String note, RequestContext context);

    IbanCheck checkIban(String iban);

    record BeneficiaryCommand(String name, String iban, String country, String currency, String email,
                              String reference) {
    }

    record IbanCheck(boolean valid, String iban, String formatted, String country, String bankCode,
                     String bankName, String bankNameAr, String errorCode, String errorMessage) {
    }
}
