package com.payops.audit.application.service;

import com.payops.audit.application.port.input.AuditAnchoringUseCase;
import com.payops.audit.application.port.output.AuditAnchorStore;
import com.payops.audit.application.port.output.AuditRepository;
import com.payops.audit.application.port.output.AuditRepository.ChainHead;
import com.payops.audit.domain.AuditAnchor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Copies the head of every tenant audit chain to the external anchor store. Only chains that
 * grew since their last anchor are written. After a restart every head is written once more,
 * which is harmless: anchors are immutable and verification uses the newest one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditAnchoringService implements AuditAnchoringUseCase {

    private final AuditRepository repository;
    private final AuditAnchorStore store;
    private final Clock clock;
    private final Map<Long, Long> lastAnchoredEntry = new ConcurrentHashMap<>();

    @Override
    @Transactional(readOnly = true)
    public int anchorChainHeads() {
        if (!store.enabled()) {
            return 0;
        }
        int written = 0;
        for (ChainHead head : repository.chainHeads()) {
            Long previous = lastAnchoredEntry.get(head.organizationId());
            if (previous != null && previous >= head.entryId()) {
                continue;
            }
            store.publish(new AuditAnchor(head.organizationId(), head.entryId(), head.entryHash(), clock.instant()));
            lastAnchoredEntry.put(head.organizationId(), head.entryId());
            written++;
        }
        return written;
    }
}
