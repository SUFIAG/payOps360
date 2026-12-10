package com.payops.screening.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.screening.application.port.input.SanctionsListUseCase;
import com.payops.screening.application.port.output.SanctionsListSource;
import com.payops.screening.application.port.output.SanctionsRepository;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.ListVersion;
import com.payops.screening.domain.SanctionsEntry;
import com.payops.screening.domain.SanctionsIndex;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Refreshes the sanctions lists. Downloads run outside any transaction; each list's entries are
 * then replaced in one transaction, so screening always sees either the old or the new list.
 * A download that would drop more than half of a list is refused (see {@link ListVersion#shrinksTooMuch}).
 */
@Slf4j
@Service
public class SanctionsListService implements SanctionsListUseCase {

    private final List<SanctionsListSource> sources;
    private final SanctionsRepository repository;
    private final SanctionsIndexHolder indexHolder;
    private final AuditTrail auditTrail;
    private final Clock clock;
    private final ReentrantLock refreshing = new ReentrantLock();

    public SanctionsListService(List<SanctionsListSource> sources, SanctionsRepository repository,
                                SanctionsIndexHolder indexHolder, AuditTrail auditTrail, Clock clock) {
        this.sources = List.copyOf(sources);
        this.repository = repository;
        this.indexHolder = indexHolder;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    @Override
    public Overview overview() {
        List<ListStatus> lists = Arrays.stream(ListSource.values()).filter(ListSource::isList)
                .map(s -> new ListStatus(s, repository.countEntries(s), repository.latestVersion(s).orElse(null),
                        repository.lastApplied(s).orElse(null)))
                .toList();
        SanctionsIndex index = indexHolder.index();
        return new Overview(lists, index.entryCount(), index.nameCount(), indexHolder.loadedAt());
    }

    @Override
    public List<RefreshOutcome> refresh(Actor actor, RequestContext context) {
        return refreshAll(actor, context);
    }

    @Override
    public List<RefreshOutcome> refreshScheduled() {
        return refreshAll(null, null);
    }

    @Override
    public int reloadIndex() {
        long versionId = repository.latestAppliedVersionId();
        List<SanctionsEntry> entries = repository.loadAll();
        SanctionsIndex index = SanctionsIndex.build(entries);
        indexHolder.replace(index, versionId, clock.instant());
        log.info("Sanctions index loaded: {} entries, {} names", index.entryCount(), index.nameCount());
        return index.entryCount();
    }

    @Override
    public boolean syncIndex() {
        if (repository.latestAppliedVersionId() == indexHolder.versionId()) {
            return false;
        }
        reloadIndex();
        return true;
    }

    private List<RefreshOutcome> refreshAll(Actor actor, RequestContext context) {
        if (!refreshing.tryLock()) {
            throw new ConflictException("REFRESH_IN_PROGRESS", "A sanctions list refresh is already running");
        }
        try {
            List<RefreshOutcome> outcomes = new ArrayList<>();
            boolean applied = false;
            for (SanctionsListSource source : sources) {
                RefreshOutcome outcome = refreshOne(source);
                outcomes.add(outcome);
                applied |= outcome.status() == ListVersion.Status.APPLIED;
                audit(actor, context, outcome);
            }
            if (applied || indexHolder.versionId() < 0) {
                reloadIndex();
            }
            return outcomes;
        } finally {
            refreshing.unlock();
        }
    }

    private RefreshOutcome refreshOne(SanctionsListSource source) {
        ListSource list = source.source();
        int previous = repository.countEntries(list);
        Instant now = clock.instant();
        SanctionsListSource.Snapshot snapshot;
        try {
            snapshot = source.fetch();
        } catch (RuntimeException e) {
            log.error("Sanctions list {} could not be downloaded or parsed", list, e);
            String message = "Download or parsing failed: " + e.getClass().getSimpleName();
            repository.recordVersion(new ListVersion(null, list, now, 0, null, ListVersion.Status.FAILED, message));
            return new RefreshOutcome(list, ListVersion.Status.FAILED, 0, previous, message);
        }
        int count = snapshot.entries().size();
        String lastSha = repository.lastApplied(list).map(ListVersion::sha256).orElse(null);
        if (previous > 0 && snapshot.sha256() != null && snapshot.sha256().equals(lastSha)) {
            repository.recordVersion(new ListVersion(null, list, now, count, snapshot.sha256(),
                    ListVersion.Status.UNCHANGED, null));
            return new RefreshOutcome(list, ListVersion.Status.UNCHANGED, count, previous, "List unchanged");
        }
        if (ListVersion.shrinksTooMuch(previous, count)) {
            String message = "Refused: the download has " + count + " entries, the loaded list " + previous;
            log.warn("Sanctions list {}: {}", list, message);
            repository.recordVersion(new ListVersion(null, list, now, count, snapshot.sha256(),
                    ListVersion.Status.REJECTED, message));
            return new RefreshOutcome(list, ListVersion.Status.REJECTED, count, previous, message);
        }
        repository.replaceEntries(new ListVersion(null, list, now, count, snapshot.sha256(),
                ListVersion.Status.APPLIED, null), snapshot.entries());
        log.info("Sanctions list {} refreshed: {} entries (was {})", list, count, previous);
        return new RefreshOutcome(list, ListVersion.Status.APPLIED, count, previous, null);
    }

    private void audit(Actor actor, RequestContext context, RefreshOutcome outcome) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("source", outcome.source().name());
        details.put("status", outcome.status().name());
        details.put("entries", String.valueOf(outcome.entryCount()));
        details.put("previousEntries", String.valueOf(outcome.previousCount()));
        details.put("trigger", actor == null ? "SCHEDULE" : "MANUAL");
        boolean ok = outcome.status() == ListVersion.Status.APPLIED || outcome.status() == ListVersion.Status.UNCHANGED;
        auditTrail.record(new AuditEntry(actor == null ? null : actor.organizationId(),
                actor == null ? null : actor.userId(), actor == null ? "system" : actor.email(),
                AuditAction.SANCTIONS_LIST_REFRESHED, "SANCTIONS_LIST", outcome.source().name(),
                ok ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE,
                context == null ? null : context.ipAddress(), context == null ? null : context.userAgent(),
                details, clock.instant()));
    }
}
