package com.payops.identity.application.service;

import com.payops.identity.domain.AuthenticationFailedException;
import com.payops.identity.domain.InvalidTokenException;
import com.payops.identity.domain.TokenPurpose;
import com.payops.identity.domain.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

/**
 * Finding #15: binding an authenticator must not be "trust on first use".
 * <p>
 * During sign-in the user has only proved the password. Before an authenticator is bound
 * they must also prove control of the mailbox, unless they redeemed an e-mailed link
 * (invitation, sign-up verification or password reset) in the last 30 minutes, which
 * already proved it. The proof is a short single-use code sent by e-mail.
 */
@Component
@RequiredArgsConstructor
class MfaEnrolmentGuard {

    /** Redeeming one of these links proves mailbox control just as well as the code does. */
    static final Set<TokenPurpose> MAILBOX_LINKS =
            EnumSet.of(TokenPurpose.INVITATION, TokenPurpose.EMAIL_VERIFICATION, TokenPurpose.PASSWORD_RESET);
    static final Duration RECENT_PROOF = Duration.ofMinutes(30);
    private static final Duration RESEND_THROTTLE = Duration.ofSeconds(60);

    private final OneTimeTokens tokens;
    private final IdentityEmails emails;
    private final Clock clock;

    boolean mailboxProofRequired(User user) {
        return tokens.lastConsumedAt(user.id(), MAILBOX_LINKS)
                .map(at -> at.isBefore(clock.instant().minus(RECENT_PROOF)))
                .orElse(true);
    }

    /** Sends a fresh code unless one was sent in the last minute (the earlier one stays valid). */
    void sendCode(User user, String ipAddress) {
        if (tokens.issuedWithin(user.id(), TokenPurpose.MFA_ENROLMENT, RESEND_THROTTLE)) {
            return;
        }
        emails.mfaEnrolmentCode(user, tokens.issueCode(user.id(), TokenPurpose.MFA_ENROLMENT), ipAddress);
    }

    /** Consumes the code; a missing or wrong code is an authentication failure for the caller to count. */
    void verifyCode(User user, String code) {
        if (code == null || code.isBlank()) {
            throw new AuthenticationFailedException("MFA_EMAIL_CODE_REQUIRED",
                    "Enter the code we sent to your e-mail address");
        }
        try {
            tokens.consume(tokens.resolveCode(user.id(), code, TokenPurpose.MFA_ENROLMENT));
        } catch (InvalidTokenException e) {
            throw new AuthenticationFailedException("MFA_EMAIL_CODE_INVALID",
                    "The e-mail code is invalid or expired");
        }
    }
}
