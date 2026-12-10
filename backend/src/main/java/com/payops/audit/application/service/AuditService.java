package com.payops.audit.application.service;

import com.payops.audit.application.port.input.AuditQueryUseCase;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.application.port.output.AuditAnchorStore;
import com.payops.audit.application.port.output.AuditRepository;
import com.payops.audit.application.port.output.AuditSealer;
import com.payops.audit.domain.AuditAnchor;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.StoredAuditEntry;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService implements AuditTrail, AuditQueryUseCase {

    private static final int VERIFY_BATCH = 1000;

    private final AuditRepository repository;
    private final AuditSealer sealer;
    private final AuditAnchorStore anchors;

    /**
     * Runs in its own transaction so the trail survives a rollback of the
     * calling operation (e.g. a rejected login still leaves a record).
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuditEntry entry) {
        try {
            repository.appendChained(entry, sealer);
        } catch (RuntimeException ex) {
            log.error("Failed to write audit entry action={} actor={}", entry.action(), entry.actorEmail(), ex);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<StoredAuditEntry> search(long organizationId, String action, PageQuery page) {
        return repository.search(organizationId, action, page);
    }

    /**
     * Walks the tenant's chain from the first row. The chain is broken when
     * <ul>
     *     <li>the first row has a previous seal (rows were removed from the start),</li>
     *     <li>a row does not link to the seal of the row before it (removed or reordered rows),</li>
     *     <li>a row's seal does not match its content (modified row), or</li>
     *     <li>an unkeyed SHA-256 row follows an HMAC row (downgrade: only rows written before
     *         the HMAC migration may use SHA-256), or</li>
     *     <li>the latest external anchor names an entry that is missing or has another seal
     *         (the chain was rewritten or truncated after it was anchored).</li>
     * </ul>
     */
    @Override
    @Transactional(readOnly = true)
    public ChainVerification verifyChain(long organizationId) {
        AnchorCheck anchorCheck;
        AuditAnchor anchor = null;
        if (!anchors.enabled()) {
            anchorCheck = AnchorCheck.NOT_CONFIGURED;
        } else {
            try {
                Optional<AuditAnchor> latest = anchors.latest(organizationId);
                anchor = latest.orElse(null);
                // Settled when the walk reaches the anchored entry.
                anchorCheck = latest.isPresent() ? null : AnchorCheck.NONE_YET;
            } catch (RuntimeException e) {
                log.warn("Audit anchor store unavailable for organisation {}: {}", organizationId, e.toString());
                anchorCheck = AnchorCheck.UNAVAILABLE;
            }
        }
        Long anchoredId = anchor == null ? null : anchor.entryId();

        long checked = 0;
        long afterId = 0;
        String expectedPrevious = null;
        boolean keyed = false;
        while (true) {
            List<StoredAuditEntry> batch = repository.chronological(organizationId, afterId, VERIFY_BATCH);
            if (batch.isEmpty()) {
                if (anchorCheck == null) {
                    // The anchored entry is gone: the chain was truncated or replaced.
                    return new ChainVerification(false, checked, anchoredId, AnchorCheck.MISMATCH, anchoredId);
                }
                return new ChainVerification(true, checked, null, anchorCheck, anchoredId);
            }
            for (StoredAuditEntry stored : batch) {
                boolean linked = Objects.equals(expectedPrevious, stored.previousHash());
                boolean downgraded = keyed && !AuditSealer.CURRENT_ALGORITHM.equals(stored.algorithm());
                boolean intact = sealer.verify(stored.entry().canonical(stored.previousHash()),
                        stored.algorithm(), stored.keyId(), stored.entryHash());
                if (!intact) {
                    String rounded = stored.entry().canonicalBeforeRounding(stored.previousHash());
                    intact = rounded != null
                            && sealer.verify(rounded, stored.algorithm(), stored.keyId(), stored.entryHash());
                }
                if (!linked || downgraded || !intact) {
                    return new ChainVerification(false, checked, stored.id(),
                            anchorCheck == null ? AnchorCheck.NOT_REACHED : anchorCheck, anchoredId);
                }
                if (anchor != null && stored.id() == anchor.entryId()) {
                    if (!stored.entryHash().equals(anchor.entryHash())) {
                        return new ChainVerification(false, checked, stored.id(), AnchorCheck.MISMATCH, anchoredId);
                    }
                    anchorCheck = AnchorCheck.VERIFIED;
                }
                keyed = AuditSealer.CURRENT_ALGORITHM.equals(stored.algorithm());
                expectedPrevious = stored.entryHash();
                afterId = stored.id();
                checked++;
            }
        }
    }
}
