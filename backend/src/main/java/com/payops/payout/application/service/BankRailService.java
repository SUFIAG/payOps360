package com.payops.payout.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.payout.application.port.input.BankRailUseCase;
import com.payops.payout.application.port.input.PayoutBatchUseCase.ExportData;
import com.payops.payout.application.port.output.BankFileChannel;
import com.payops.payout.application.port.output.BankFileFormat;
import com.payops.payout.application.port.output.BankFileFormat.StatusReport;
import com.payops.payout.application.port.output.BankFileFormat.TransactionStatus;
import com.payops.payout.application.port.output.BankFileRepository;
import com.payops.payout.application.port.output.BankFileRepository.BankFile;
import com.payops.payout.application.port.output.PayoutRepository;
import com.payops.payout.application.port.output.PayoutSettingsRepository;
import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutSettings;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bank host-to-host payouts.
 *
 * <p>Out: SUBMITTED items of each batch are written as one pain.001 file and put in the outbound
 * folder inside the transaction that marks them filed, so a failed upload leaves them unfiled for the
 * next run. (If the commit itself failed after a successful upload, the next file would repeat the
 * transactions; banks reject a repeated EndToEndId, and the operator sees both files in the log.)
 *
 * <p>In: each pain.002 settles items by OrgnlEndToEndId: a success status (configurable) makes the
 * item SUCCEEDED, RJCT makes it FAILED with the bank's reason code, anything else leaves it
 * SUBMITTED. A group-level RJCT without transaction details fails every item of the original file.
 * Batches finish in the payout processor's next run, once no item is open.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankRailService implements BankRailUseCase {

    private static final int BATCHES_PER_RUN = 50;
    private static final int MAX_UPLOAD = 10 * 1024 * 1024;

    private final BankFileRepository files;
    private final BankFileChannel channel;
    private final BankFileFormat format;
    private final PayoutRepository payouts;
    private final PayoutSettingsRepository settingsRepository;
    private final PayoutAudit audit;
    private final BankRailSettings settings;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public int exportFiles() {
        int written = 0;
        for (long[] pair : files.unfiledBatches(BATCHES_PER_RUN)) {
            try {
                Boolean done = transactions.execute(tx -> exportBatch(pair[0], pair[1]));
                if (Boolean.TRUE.equals(done)) {
                    written++;
                }
            } catch (RuntimeException e) {
                log.error("Bank file for payout batch {} could not be written; retried next run", pair[1], e);
            }
        }
        return written;
    }

    private boolean exportBatch(long organizationId, long batchId) {
        List<PayoutItem> items = files.unfiledItems(organizationId, batchId);
        Optional<PayoutBatch> batch = payouts.findBatch(organizationId, batchId);
        if (items.isEmpty() || batch.isEmpty()) {
            return false;
        }
        Instant now = clock.instant();
        PayoutSettings ps = settingsRepository.find(organizationId).orElse(PayoutSettings.defaults(organizationId));
        ExportData data = new ExportData(batch.get(), items, ps, ps.debtorName() == null ? "PayOps360" : ps.debtorName());
        String messageId = format.messageId(data, now);
        byte[] xml = format.pain001(data, now, messageId);
        String fileName = messageId + ".xml";
        long fileId = files.recordFile(organizationId, "OUT", fileName, messageId, sha256(xml), items.size(), "SENT",
                null, now);
        files.markFiled(items.stream().map(PayoutItem::id).toList(), fileId);
        channel.putOutbound(fileName, xml);
        audit.record(Actor.system(organizationId), AuditAction.ISO20022_EXPORTED, "PAYOUT_BATCH",
                String.valueOf(batchId), RequestContext.internal(), Map.of("message", "pain.001.001.09",
                        "file", fileName, "items", String.valueOf(items.size()), "channel", "bank-h2h"));
        return true;
    }

    @Override
    public int importStatusReports() {
        int processed = 0;
        for (String name : channel.listInbound()) {
            try {
                if (!files.fileKnown("IN", name)) {
                    byte[] content = channel.readInbound(name);
                    transactions.executeWithoutResult(tx -> apply(null, name, content));
                    processed++;
                }
                channel.archiveInbound(name);
            } catch (RuntimeException e) {
                log.error("Bank status report {} could not be processed", name, e);
                try {
                    transactions.executeWithoutResult(tx -> files.recordFile(null, "IN", name, null, "-", 0,
                            "REJECTED", truncate(e.getMessage()), clock.instant()));
                    channel.archiveInbound(name);
                } catch (RuntimeException again) {
                    log.error("Could not quarantine bank file {}", name, again);
                }
            }
        }
        return processed;
    }

    @Override
    public ImportResult applyUploadedReport(Actor actor, String fileName, byte[] content, RequestContext context) {
        if (content == null || content.length == 0 || content.length > MAX_UPLOAD) {
            throw new DomainException("BANK_FILE_INVALID", "Upload a pain.002 file of at most 10 MB");
        }
        String name = "upload-" + actor.organizationId() + "-" + clock.instant().toEpochMilli() + "-"
                + (fileName == null ? "pain002.xml" : fileName.replaceAll("[^A-Za-z0-9._-]", "_"));
        ImportResult result = transactions.execute(tx -> apply(actor.organizationId(), name, content));
        audit.record(actor, AuditAction.PAYOUT_COMPLETED, "PAYOUT_BANK_FILE", name, context, Map.of(
                "succeeded", String.valueOf(result.succeeded()), "failed", String.valueOf(result.failed()),
                "pending", String.valueOf(result.pending()), "unmatched", String.valueOf(result.unmatched())));
        return result;
    }

    @Override
    public List<BankFile> files(long organizationId) {
        return files.recentFiles(organizationId, 100);
    }

    private ImportResult apply(Long organizationId, String name, byte[] content) {
        StatusReport report;
        try {
            report = format.parsePain002(content);
        } catch (IllegalArgumentException e) {
            throw new DomainException("BANK_FILE_INVALID", "Not a readable pain.002 status report: " + e.getMessage());
        }
        Instant now = clock.instant();
        List<TransactionStatus> lines = new ArrayList<>(report.transactions());
        if (lines.isEmpty() && report.groupStatus() != null && report.originalMessageId() != null) {
            Optional<Long> original = files.outboundFileByMessageId(report.originalMessageId());
            if (original.isPresent()) {
                for (String e2e : files.submittedEndToEndIds(original.get())) {
                    lines.add(new TransactionStatus(e2e, report.groupStatus(), report.groupReasonCode(), null, null));
                }
            }
        }
        int ok = 0;
        int failed = 0;
        int pending = 0;
        int unmatched = 0;
        for (TransactionStatus line : lines) {
            String status = line.status() == null ? "" : line.status();
            boolean success = settings.successStatuses().contains(status);
            boolean reject = "RJCT".equals(status);
            if (!success && !reject) {
                pending++;
                continue;
            }
            String reason = reject ? ("Rejected by the bank" + (line.additionalInfo() == null ? ""
                    : ": " + line.additionalInfo())) : null;
            Optional<PayoutItem> settled = files.settle(line.endToEndId(), success,
                    line.bankReference(), reject ? (line.reasonCode() == null ? "RJCT" : line.reasonCode()) : null,
                    reason == null ? null : truncate(reason), now);
            if (settled.isEmpty()) {
                unmatched++;
                continue;
            }
            if (success) {
                ok++;
            } else {
                failed++;
                PayoutItem item = settled.get();
                Map<String, String> details = new LinkedHashMap<>();
                details.put("batchId", String.valueOf(item.batchId()));
                details.put("endToEndId", item.endToEndId());
                details.put("amount", item.amount().toPlainString());
                details.put("currency", item.currency());
                details.put("failureCode", item.failureCode() == null ? "RJCT" : item.failureCode());
                audit.record(Actor.system(item.organizationId()), AuditAction.PAYOUT_FAILED, "PAYOUT_ITEM",
                        String.valueOf(item.id()), RequestContext.internal(), details);
            }
        }
        files.recordFile(organizationId, "IN", name, report.originalMessageId(), sha256(content), lines.size(),
                "PROCESSED", "succeeded=" + ok + " failed=" + failed + " pending=" + pending + " unmatched=" + unmatched,
                now);
        return new ImportResult(ok, failed, pending, unmatched);
    }

    private static String truncate(String value) {
        return value == null ? null : value.length() <= 500 ? value : value.substring(0, 500);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
