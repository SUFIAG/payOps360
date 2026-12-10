package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RateLimiter;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.RateLimitExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

/**
 * Checks that an e-mail address is free before an admin invites or creates a user.
 * <p>
 * E-mail addresses are unique across all tenants, so a collision tells the admin that the
 * address has an account somewhere (cross-tenant enumeration). This is an accepted residual
 * risk (roadmap Phase 2 decision); it is contained, not removed:
 * <ul>
 *     <li>the error never says whether the account is in this organisation or another one;</li>
 *     <li>every collision is audited ({@code EMAIL_UNAVAILABLE}, address masked) and counted in the
 *         {@code payops.audit.events} metric, which drives the enumeration alert;</li>
 *     <li>an organisation gets {@value #COLLISIONS_PER_DAY} collisions per rolling 24 hours. After
 *         that, every invite or create by that organisation is refused with 429 until the window
 *         moves, so success versus failure stops leaking anything.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class EmailAvailability {

    static final int COLLISIONS_PER_DAY = 10;
    private static final Duration WINDOW = Duration.ofHours(24);

    private final UserRepository users;
    private final RateLimiter rateLimiter;
    private final AuditTrail auditTrail;
    private final Clock clock;

    void requireAvailable(Actor actor, String normalizedEmail, RequestContext context) {
        String key = "email-collision:org:" + actor.organizationId();
        long blockedFor = rateLimiter.peek(key, COLLISIONS_PER_DAY, WINDOW);
        if (blockedFor > 0) {
            audit(actor, normalizedEmail, context, AuditOutcome.DENIED, "throttled");
            throw new RateLimitExceededException(blockedFor);
        }
        if (!users.existsByEmail(normalizedEmail)) {
            return;
        }
        rateLimiter.tryAcquire(key, COLLISIONS_PER_DAY, WINDOW);
        audit(actor, normalizedEmail, context, AuditOutcome.FAILURE, "collision");
        throw new ConflictException("EMAIL_UNAVAILABLE", "This email address cannot be used for a new user");
    }

    private void audit(Actor actor, String email, RequestContext context, AuditOutcome outcome, String reason) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.EMAIL_UNAVAILABLE, "USER", null, outcome, context.ipAddress(), context.userAgent(),
                Map.of("email", mask(email), "reason", reason), clock.instant()));
    }

    /** {@code jane.doe@example.com} becomes {@code j***@example.com}. */
    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
