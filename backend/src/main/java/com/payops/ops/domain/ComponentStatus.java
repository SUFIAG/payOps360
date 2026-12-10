package com.payops.ops.domain;

import java.util.Collection;

/** Health of one platform component, ordered from best to worst. */
public enum ComponentStatus {
    OPERATIONAL,
    DEGRADED,
    PARTIAL_OUTAGE,
    MAJOR_OUTAGE;

    public ComponentStatus worst(ComponentStatus other) {
        return other != null && other.ordinal() > ordinal() ? other : this;
    }

    public static ComponentStatus worstOf(Collection<ComponentStatus> statuses) {
        ComponentStatus result = OPERATIONAL;
        for (ComponentStatus s : statuses) {
            result = result.worst(s);
        }
        return result;
    }
}
