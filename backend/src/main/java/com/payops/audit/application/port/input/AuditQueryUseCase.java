package com.payops.audit.application.port.input;

import com.payops.audit.domain.StoredAuditEntry;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

public interface AuditQueryUseCase {

    PageResult<StoredAuditEntry> search(long organizationId, String action, PageQuery page);

    ChainVerification verifyChain(long organizationId);

    /**
     * @param anchor           outcome of the check against the external anchor store
     * @param anchoredEntryId  the entry the latest anchor fixes, when there is one
     */
    record ChainVerification(boolean intact, long entriesChecked, Long firstBrokenEntryId, AnchorCheck anchor,
                             Long anchoredEntryId) {
    }

    enum AnchorCheck {
        /** The latest external anchor matches the chain. */
        VERIFIED,
        /** The chain no longer contains the anchored entry with the anchored seal. */
        MISMATCH,
        /** The database chain is broken before the anchored entry, which was therefore not compared. */
        NOT_REACHED,
        /** No anchor has been written for this tenant yet. */
        NONE_YET,
        /** The anchor store could not be read; only the database chain was checked. */
        UNAVAILABLE,
        /** No anchor store is configured (local development). */
        NOT_CONFIGURED
    }
}
