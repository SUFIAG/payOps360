package com.payops.ops.application.port.input;

import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.util.List;

/** SOC 2 evidence package (ZIP) for the caller's own organisation. */
public interface EvidenceExportUseCase {

    /** Longest audit-log period one export may cover. */
    int MAX_PERIOD_DAYS = 366;
    /** Default audit-log period when none is given. */
    int DEFAULT_PERIOD_DAYS = 90;

    /**
     * @param from start of the audit-log period (inclusive); null: {@code to} minus 90 days
     * @param to   end of the audit-log period (exclusive); null: now
     */
    EvidenceArchive export(Actor actor, Instant from, Instant to, RequestContext context);

    record EvidenceArchive(String fileName, byte[] content, String sha256, List<String> files) {
    }
}
