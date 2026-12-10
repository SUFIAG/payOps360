package com.payops.identity.application.port.input;

import com.payops.shared.application.RequestContext;

public interface AuthenticationUseCase {

    AuthOutcome login(String email, String password, RequestContext context);

    AuthOutcome completeMfa(String challengeToken, String code, RequestContext context);

    /** Stages a secret; when mailbox proof is needed it also e-mails a code (see {@code emailCodeRequired}). */
    MfaEnrollment beginEnrollment(String challengeToken, RequestContext context);

    AuthOutcome completeEnrollment(String challengeToken, String code, String emailCode, RequestContext context);

    AuthOutcome refresh(String refreshToken, RequestContext context);

    void logout(String refreshToken, RequestContext context);
}
