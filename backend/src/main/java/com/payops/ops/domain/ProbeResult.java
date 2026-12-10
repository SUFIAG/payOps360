package com.payops.ops.domain;

/** What an automatic health check found for one component. {@code detail} is for operators only. */
public record ProbeResult(StatusComponent component, ComponentStatus status, String detail) {

    public static ProbeResult ok(StatusComponent component, String detail) {
        return new ProbeResult(component, ComponentStatus.OPERATIONAL, detail);
    }
}
