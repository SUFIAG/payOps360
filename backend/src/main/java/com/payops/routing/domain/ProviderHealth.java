package com.payops.routing.domain;

/** The routing module's view of a provider's latest health verdict. */
public enum ProviderHealth {
    HEALTHY,
    /** Below its SLA: used only when no healthy candidate is left. */
    DEGRADED,
    /** Far below its SLA (provider health CRITICAL): never routed to. */
    DOWN,
    /** Not enough traffic to judge; treated as healthy. */
    UNKNOWN
}
