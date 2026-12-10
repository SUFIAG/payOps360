package com.payops.identity.adapter.input.security;

import com.payops.identity.application.port.input.SessionValidationUseCase;
import com.payops.shared.application.SessionLiveness;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Lets the shared live stream ask identity whether a session is still active. */
@Component
@RequiredArgsConstructor
class SessionLivenessAdapter implements SessionLiveness {

    private final SessionValidationUseCase sessionValidation;

    @Override
    public boolean isActive(UUID sessionId) {
        return sessionValidation.isSessionActive(sessionId);
    }
}
