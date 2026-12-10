package com.payops.fraud.domain;

/** BLOCK entries force a BLOCK decision; ALLOW entries short-circuit evaluation to ALLOW. */
public enum ListType {
    BLOCK, ALLOW
}
