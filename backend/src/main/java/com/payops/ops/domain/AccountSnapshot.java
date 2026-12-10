package com.payops.ops.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One user account as an access reviewer sees it. {@link #findings} flags what a quarterly
 * access review (SOC 2 CC6.2 / CC6.3) must look at.
 */
public record AccountSnapshot(long userId, String email, String fullName, String role, String status,
                              boolean mfaEnabled, Instant lastLoginAt, Instant createdAt, Instant passwordChangedAt,
                              boolean scimProvisioned) {

    /** No sign-in for this long: the account should be justified or disabled. */
    public static final Duration INACTIVE_AFTER = Duration.ofDays(90);
    /** Roles that can change configuration, money movement or users. */
    public static final Set<String> PRIVILEGED_ROLES = Set.of("ADMIN", "OPERATIONS_MANAGER");

    public enum Finding {
        /** Active account that never signed in. */
        NEVER_SIGNED_IN,
        /** Active account without a sign-in for 90 days. */
        INACTIVE_90_DAYS,
        /** ADMIN or OPERATIONS_MANAGER without MFA. */
        PRIVILEGED_WITHOUT_MFA,
        /** The organisation requires MFA but this active user has not enrolled. */
        MFA_NOT_ENROLLED
    }

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    public List<Finding> findings(boolean organizationRequiresMfa, Instant now) {
        List<Finding> findings = new ArrayList<>();
        if (!active()) {
            return findings;
        }
        if (lastLoginAt == null) {
            if (createdAt != null && createdAt.isBefore(now.minus(Duration.ofDays(14)))) {
                findings.add(Finding.NEVER_SIGNED_IN);
            }
        } else if (lastLoginAt.isBefore(now.minus(INACTIVE_AFTER))) {
            findings.add(Finding.INACTIVE_90_DAYS);
        }
        if (!mfaEnabled && PRIVILEGED_ROLES.contains(role)) {
            findings.add(Finding.PRIVILEGED_WITHOUT_MFA);
        }
        if (!mfaEnabled && organizationRequiresMfa) {
            findings.add(Finding.MFA_NOT_ENROLLED);
        }
        return findings;
    }
}
