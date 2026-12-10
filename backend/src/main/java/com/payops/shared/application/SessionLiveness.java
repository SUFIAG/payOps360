package com.payops.shared.application;

import java.util.UUID;

/**
 * Output port used by long-lived connections (the live stream) to re-check that the
 * sign-in session behind them is still valid (not logged out, revoked or expired).
 */
public interface SessionLiveness {

    boolean isActive(UUID sessionId);
}
