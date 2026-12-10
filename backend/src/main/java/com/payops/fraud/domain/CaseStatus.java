package com.payops.fraud.domain;

/**
 * PENDING: a REVIEW decision waiting for a reviewer. APPROVED / DECLINED: the reviewer's decision.
 * BLOCKED: the payment was blocked automatically. SHADOW: shadow rules alone would have raised a
 * REVIEW or BLOCK; recorded for tuning, nothing was enforced.
 */
public enum CaseStatus {
    PENDING, APPROVED, DECLINED, BLOCKED, SHADOW
}
