package com.payops.aml.application.port.output;

import com.payops.aml.application.port.input.AmlCaseUseCase.CaseFilter;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseSummary;
import com.payops.aml.application.port.input.AmlCaseUseCase.Kpis;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.CustomerHistory.PriorAlert;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AmlCaseRepository {

    /** Transaction-scoped lock serialising case grouping for one customer. */
    void lockCustomer(long organizationId, String customerRef);

    Optional<AmlCase> findActive(long organizationId, String customerRef);

    Optional<AmlCase> findById(long organizationId, long id);

    AmlCase insert(AmlCase amlCase);

    /** Saves workflow fields with optimistic locking. @throws org.springframework.dao.OptimisticLockingFailureException */
    AmlCase update(AmlCase amlCase);

    /** Saves severity and due date only (monitoring), without touching the version. */
    void updateSeverity(AmlCase amlCase);

    /** @return the stored alert, or empty when this payment and rule already alerted */
    Optional<AmlAlert> insertAlert(AmlAlert alert);

    boolean alertExists(long organizationId, String paymentReference, String rule);

    List<AmlAlert> alerts(long organizationId, long caseId);

    List<PriorAlert> priorAlerts(long organizationId, String customerRef, Instant from);

    void insertEvent(AmlCaseEvent event);

    List<AmlCaseEvent> events(long organizationId, long caseId);

    PageResult<CaseSummary> search(long organizationId, CaseFilter filter, PageQuery page, Instant now);

    Kpis kpis(long organizationId, Instant now);
}
