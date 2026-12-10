package com.payops.routing.domain;

/** How a rule orders its target providers before health filtering. */
public enum RoutingStrategy {
    /** Targets in the order they are listed: the first healthy one wins. */
    PRIORITY,
    /** Lowest expected fee for this payment first (fee schedule, else catalogue cost); unknown cost last. */
    LOWEST_COST,
    /** Highest recent success rate first (latest provider health snapshot); unknown rate last. */
    HIGHEST_SUCCESS_RATE,
    /** Percentage split, deterministic per payment key; the remaining targets are fallbacks. */
    WEIGHTED
}
