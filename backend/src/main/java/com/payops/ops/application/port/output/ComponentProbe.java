package com.payops.ops.application.port.output;

import com.payops.ops.domain.ProbeResult;

import java.util.List;

/**
 * Automatic health checks of the platform components, derived from the same signals as the
 * CloudWatch alarms (database reachability and pool waits, Redis fallback, job queue, e-mail
 * outbox, webhook failures, API 5xx share). Implementations must never throw: a check that
 * cannot run reports its component as degraded.
 */
public interface ComponentProbe {

    List<ProbeResult> probeAll();
}
