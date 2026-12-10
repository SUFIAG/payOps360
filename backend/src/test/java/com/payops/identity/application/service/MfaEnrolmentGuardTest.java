package com.payops.identity.application.service;

import com.payops.identity.domain.AuthenticationFailedException;
import com.payops.identity.domain.Organization;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.TokenPurpose;
import com.payops.identity.domain.User;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Finding #15: a password alone must not be enough to bind an authenticator. */
class MfaEnrolmentGuardTest {

    private static final Pattern CODE = Pattern.compile("[A-Z2-9]{4}-[A-Z2-9]{4}");

    private final IdentityFakes fx = new IdentityFakes();
    private final MfaEnrolmentGuard guard = new MfaEnrolmentGuard(fx.tokens,
            fx.emails(IdentityFakes.onboarding(false)), fx.clock);

    private User user() {
        Organization org = fx.organization("Acme");
        return fx.users.save(User.register(org.id(), "dana@acme.com", "Dana", fx.hasher.hash("x"), Role.ANALYST,
                false, IdentityFakes.START));
    }

    private String mailedCode() {
        String body = fx.outbox.get(fx.outbox.size() - 1).content().text();
        Matcher m = CODE.matcher(body);
        assertThat(m.find()).as("code in e-mail").isTrue();
        return m.group();
    }

    @Test
    void proofRequiredWithoutRecentMailboxLink() {
        assertThat(guard.mailboxProofRequired(user())).isTrue();
    }

    @Test
    void recentlyRedeemedInvitationCountsAsProofButExpires() {
        User user = user();
        String raw = fx.tokens.issue(user.id(), TokenPurpose.INVITATION);
        fx.tokens.consume(fx.tokens.resolve(raw, TokenPurpose.INVITATION));
        assertThat(guard.mailboxProofRequired(user)).isFalse();
        fx.clock.advance(Duration.ofMinutes(31));
        assertThat(guard.mailboxProofRequired(user)).isTrue();
    }

    @Test
    void mailedCodeWorksOnceAndOnlyForItsUser() {
        User user = user();
        guard.sendCode(user, "203.0.113.9");
        String code = mailedCode();

        User other = fx.users.save(User.register(user.organizationId(), "eve@acme.com", "Eve", fx.hasher.hash("x"),
                Role.ANALYST, false, IdentityFakes.START));
        assertThatThrownBy(() -> guard.verifyCode(other, code)).isInstanceOf(AuthenticationFailedException.class);

        guard.verifyCode(user, code.toLowerCase());
        assertThatThrownBy(() -> guard.verifyCode(user, code)).isInstanceOf(AuthenticationFailedException.class);
    }

    @Test
    void missingOrExpiredCodeIsRejected() {
        User user = user();
        assertThatThrownBy(() -> guard.verifyCode(user, " ")).isInstanceOf(AuthenticationFailedException.class)
                .hasMessageContaining("code");
        guard.sendCode(user, "203.0.113.9");
        String code = mailedCode();
        fx.clock.advance(Duration.ofMinutes(11));
        assertThatThrownBy(() -> guard.verifyCode(user, code)).isInstanceOf(AuthenticationFailedException.class);
    }

    @Test
    void resendIsThrottled() {
        User user = user();
        guard.sendCode(user, "ip");
        guard.sendCode(user, "ip");
        assertThat(fx.outbox).hasSize(1);
        fx.clock.advance(Duration.ofSeconds(61));
        guard.sendCode(user, "ip");
        assertThat(fx.outbox).hasSize(2);
    }
}
