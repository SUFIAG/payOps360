package com.payops.audit.application.port.input;

public interface AuditAnchoringUseCase {

    /**
     * Publishes the current head of every tenant chain that has grown since its last anchor.
     *
     * @return the number of anchors written
     */
    int anchorChainHeads();
}
