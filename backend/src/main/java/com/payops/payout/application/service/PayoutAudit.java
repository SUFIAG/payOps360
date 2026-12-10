package com.payops.payout.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;

/** Writes the payout module's audit entries. */
@Component
@RequiredArgsConstructor
class PayoutAudit {

    private final AuditTrail auditTrail;
    private final Clock clock;

    void record(Actor actor, AuditAction action, String resourceType, String resourceId, RequestContext context,
                Map<String, String> details) {
        RequestContext ctx = context == null ? RequestContext.internal() : context;
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.isSystem() ? null : actor.userId(),
                actor.email(), action, resourceType, resourceId, AuditOutcome.SUCCESS, ctx.ipAddress(),
                ctx.userAgent(), details, clock.instant()));
    }
}
