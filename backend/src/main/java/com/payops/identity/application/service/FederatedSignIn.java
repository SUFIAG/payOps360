package com.payops.identity.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.AuthOutcome;
import com.payops.identity.application.port.output.SeatAllowance;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.AccountAccessDeniedException;
import com.payops.identity.domain.EmailAddress;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoLoginException;
import com.payops.identity.domain.TokenPurpose;
import com.payops.identity.domain.User;
import com.payops.identity.domain.UserStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.QuotaExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The part of single sign-on shared by OIDC and SAML once the identity provider's statement is
 * verified: the e-mail address must be present, not marked unverified and inside the
 * organisation's domains; the user is looked up in that organisation only; with just-in-time
 * provisioning an unknown user is created with the default role and no password (a plan seat is
 * required). The session is issued exactly like password sign-in, without the TOTP step (the
 * identity provider owns MFA for SSO users).
 */
@Component
@RequiredArgsConstructor
class FederatedSignIn {

    private final UserRepository users;
    private final SeatAllowance seats;
    private final OneTimeTokens oneTimeTokens;
    private final SessionIssuer sessionIssuer;
    private final AuditTrail auditTrail;
    private final Clock clock;

    /**
     * @param emailVerified null when the identity provider does not say
     * @param displayName   name from the provider, may be null
     */
    AuthOutcome.Authenticated signIn(SsoConfiguration config, String rawEmail, Boolean emailVerified,
                                     String displayName, RequestContext context) {
        long organizationId = config.organizationId();
        String email;
        try {
            email = EmailAddress.normalize(rawEmail);
        } catch (DomainException e) {
            throw failure(organizationId, null, "EMAIL_MISSING", context);
        }
        if (Boolean.FALSE.equals(emailVerified)) {
            throw failure(organizationId, email, "EMAIL_NOT_VERIFIED", context);
        }
        if (!config.coversEmail(email)) {
            throw failure(organizationId, email, "DOMAIN_NOT_ALLOWED", context);
        }

        User user = users.findByEmailForUpdate(email).orElse(null);
        if (user != null && user.organizationId() != organizationId) {
            throw failure(organizationId, email, "ACCOUNT_IN_OTHER_ORGANIZATION", context);
        }
        if (user == null) {
            user = provision(config, email, displayName, context);
        }
        if (user.status() == UserStatus.DISABLED) {
            audit(organizationId, user.id(), email, AuditAction.SSO_LOGIN_FAILED, AuditOutcome.DENIED, context,
                    Map.of("reason", "ACCOUNT_DISABLED"));
            throw new AccountAccessDeniedException("ACCOUNT_DISABLED",
                    "Your account is disabled. Contact your administrator.");
        }
        if (user.status() == UserStatus.INVITED) {
            oneTimeTokens.revokeAll(user.id(), TokenPurpose.INVITATION);
        }
        user.confirmIdentityThroughSso();
        AuthOutcome.Authenticated outcome = sessionIssuer.issueFederated(user, context, "SSO");
        audit(organizationId, user.id(), email, AuditAction.SSO_LOGIN, AuditOutcome.SUCCESS, context,
                Map.of("issuer", config.identityProvider(), "protocol", config.protocol().name()));
        return outcome;
    }

    private User provision(SsoConfiguration config, String email, String displayName, RequestContext context) {
        long organizationId = config.organizationId();
        if (!config.jitProvisioning()) {
            throw failure(organizationId, email, "NO_ACCOUNT", context);
        }
        try {
            seats.require(Actor.system(organizationId), users.countSeats(organizationId) + 1);
        } catch (QuotaExceededException e) {
            audit(organizationId, null, email, AuditAction.SSO_LOGIN_FAILED, AuditOutcome.DENIED, context,
                    Map.of("reason", "SEAT_LIMIT"));
            throw e;
        }
        User created = users.save(User.provisionExternal(organizationId, email, displayName(displayName, email),
                config.defaultRole(), true, clock.instant()));
        audit(organizationId, created.id(), email, AuditAction.USER_CREATED, AuditOutcome.SUCCESS, context,
                Map.of("source", config.usesSaml() ? "SAML_JIT" : "SSO_JIT", "role", created.role().name()));
        return created;
    }

    static String displayName(String name, String email) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            value = email.substring(0, email.indexOf('@'));
        }
        return value.length() > 200 ? value.substring(0, 200) : value;
    }

    /** Audits SSO_LOGIN_FAILED with the reason and returns the generic exception to throw. */
    SsoLoginException failure(Long organizationId, String email, String reason, RequestContext context) {
        audit(organizationId, null, email, AuditAction.SSO_LOGIN_FAILED, AuditOutcome.FAILURE, context,
                Map.of("reason", reason));
        return new SsoLoginException(reason);
    }

    void audit(Long organizationId, Long userId, String email, AuditAction action, AuditOutcome outcome,
               RequestContext context, Map<String, String> details) {
        auditTrail.record(new AuditEntry(organizationId, userId, email, action, "USER",
                userId == null ? null : String.valueOf(userId), outcome, context.ipAddress(), context.userAgent(),
                new LinkedHashMap<>(details), clock.instant()));
    }
}
