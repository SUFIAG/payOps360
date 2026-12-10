package com.payops.kyc.application.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.kyc.application.port.input.KycMonitoringUseCase;
import com.payops.kyc.application.port.input.KycUseCase;
import com.payops.kyc.application.port.input.KycWebhookUseCase;
import com.payops.kyc.application.port.output.KycRepository;
import com.payops.kyc.application.port.output.KycScreening;
import com.payops.kyc.application.port.output.KycSecretVault;
import com.payops.kyc.domain.KycEvent;
import com.payops.kyc.domain.KycProfile;
import com.payops.kyc.domain.KycStatus;
import com.payops.kyc.domain.KycWebhookSignature;
import com.payops.kyc.domain.PartyType;
import com.payops.kyc.domain.RiskAssessment;
import com.payops.kyc.domain.RiskLevel;
import com.payops.kyc.domain.SumsubWebhook;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Customer due diligence. Every profile is screened against the sanctions and PEP lists and
 * risk-rated; a verified profile is reviewed again after 3, 2 or 1 years by risk. A KYC vendor
 * reports its verdicts through a signed webhook; a HIGH-risk customer always needs a person
 * (not the one who created the profile) to sign off, whatever the vendor says.
 */
@Slf4j
@Service
@Transactional
public class KycService implements KycUseCase, KycWebhookUseCase, KycMonitoringUseCase {

    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");
    private static final String WEBHOOK_PATH = "/api/v1/webhooks/kyc/";

    private final KycRepository profiles;
    private final KycScreening screening;
    private final KycSecretVault vault;
    private final AuditTrail auditTrail;
    private final ObjectMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public KycService(KycRepository profiles, KycScreening screening, KycSecretVault vault, AuditTrail auditTrail,
                      ObjectMapper json, Clock clock) {
        this.profiles = profiles;
        this.screening = screening;
        this.vault = vault;
        this.auditTrail = auditTrail;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ profiles

    @Override
    public KycProfile upsert(Actor actor, ProfileCommand c, RequestContext context) {
        long org = actor.organizationId();
        ProfileCommand cmd = normalize(c);
        Instant now = clock.instant();
        Optional<KycProfile> existing = profiles.findByCustomer(org, cmd.customerRef());
        KycProfile saved;
        if (existing.isEmpty()) {
            KycProfile fresh = new KycProfile(null, org, cmd.customerRef(), cmd.partyType(), cmd.fullName(),
                    cmd.country(), cmd.dateOfBirth(), cmd.registrationNo(), KycStatus.PENDING, RiskLevel.MEDIUM,
                    List.of(), false, false, null, null, null, null, null, actor.email(), null, null, null, null, now,
                    now, 0);
            saved = profiles.insert(screen(fresh, now));
            profiles.addEvent(org, saved.id(), "CREATED", null, KycStatus.PENDING, actor.email(),
                    "Risk " + saved.riskLevel() + reasons(saved));
        } else {
            KycProfile current = existing.get();
            boolean changed = current.identityDiffers(cmd.partyType(), cmd.fullName(), cmd.country(),
                    cmd.dateOfBirth(), cmd.registrationNo());
            KycProfile updated = screen(current.withDetails(cmd.partyType(), cmd.fullName(), cmd.country(),
                    cmd.dateOfBirth(), cmd.registrationNo(), now), now);
            if (changed && current.status() != KycStatus.PENDING && current.status() != KycStatus.REJECTED) {
                updated = updated.withStatus(KycStatus.PENDING, null, null, now);
            }
            saved = profiles.update(updated);
            profiles.addEvent(org, saved.id(), "UPDATED", current.status(), saved.status(), actor.email(),
                    (changed ? "Identity data changed. " : "") + "Risk " + saved.riskLevel() + reasons(saved));
        }
        audit(actor, AuditAction.KYC_PROFILE_CHANGED, saved, context, Map.of("risk", saved.riskLevel().name(),
                "status", saved.status().name(), "created", String.valueOf(existing.isEmpty())));
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public KycProfile get(long organizationId, long id) {
        return profiles.find(organizationId, id).orElseThrow(() -> new NotFoundException("KYC profile", id));
    }

    @Override
    @Transactional(readOnly = true)
    public KycProfile byCustomer(long organizationId, String customerRef) {
        return profiles.findByCustomer(organizationId, customerRef == null ? "" : customerRef.trim())
                .orElseThrow(() -> new NotFoundException("KYC profile", customerRef));
    }

    @Override
    @Transactional(readOnly = true)
    public List<KycEvent> events(long organizationId, long id) {
        get(organizationId, id);
        return profiles.events(organizationId, id);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<KycProfile> search(long organizationId, Filter filter, PageQuery page) {
        return profiles.search(organizationId, filter == null ? new Filter(null, null, null) : filter, page);
    }

    @Override
    public KycProfile decide(Actor actor, long id, boolean verify, String note, RequestContext context) {
        KycProfile p = get(actor.organizationId(), id);
        if (p.status() == KycStatus.REJECTED || (p.status() == KycStatus.VERIFIED && verify)) {
            throw new ConflictException("KYC_ALREADY_DECIDED", "The profile is already " + p.status());
        }
        String trimmed = note == null ? "" : note.strip();
        if (!verify && trimmed.isEmpty()) {
            throw new DomainException("KYC_NOTE_REQUIRED", "A reason is required to reject a profile");
        }
        if (verify && p.riskLevel() == RiskLevel.HIGH) {
            if (trimmed.isEmpty()) {
                throw new DomainException("KYC_NOTE_REQUIRED",
                        "Enhanced due diligence: record the source of funds and the basis for approval");
            }
            if (p.createdByEmail().equalsIgnoreCase(actor.email())) {
                throw new ConflictException("FOUR_EYES_REQUIRED",
                        "A HIGH-risk profile must be approved by someone other than its creator");
            }
        }
        KycStatus to = verify ? KycStatus.VERIFIED : KycStatus.REJECTED;
        KycProfile saved = profiles.update(p.withStatus(to, actor.email(), trimmed.isEmpty() ? null : trimmed,
                clock.instant()));
        profiles.addEvent(actor.organizationId(), id, verify ? "VERIFIED" : "REJECTED", p.status(), to, actor.email(),
                trimmed.isEmpty() ? null : trimmed);
        audit(actor, AuditAction.KYC_DECISION, saved, context, Map.of("decision", to.name(),
                "risk", saved.riskLevel().name()));
        return saved;
    }

    @Override
    public KycProfile rescreen(Actor actor, long id, RequestContext context) {
        KycProfile p = get(actor.organizationId(), id);
        KycProfile saved = applyRescreen(p, actor.email());
        audit(actor, AuditAction.KYC_PROFILE_CHANGED, saved, context, Map.of("rescreen", "true",
                "risk", saved.riskLevel().name()));
        return saved;
    }

    // ------------------------------------------------------------------ webhook settings

    @Override
    public WebhookSettings rotateWebhook(Actor actor, RequestContext context) {
        long org = actor.organizationId();
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String secret = "kyc_" + HexFormat.of().formatHex(raw);
        UUID endpoint = profiles.settings(org).map(KycRepository.Settings::endpointId).orElseGet(UUID::randomUUID);
        profiles.saveSettings(org, endpoint, vault.encrypt(secret));
        auditTrail.record(new AuditEntry(org, actor.userId(), actor.email(), AuditAction.KYC_WEBHOOK_ROTATED,
                "KYC_WEBHOOK", endpoint.toString(), AuditOutcome.SUCCESS, context == null ? null : context.ipAddress(),
                context == null ? null : context.userAgent(), new LinkedHashMap<>(), clock.instant()));
        return new WebhookSettings(true, endpoint.toString(), WEBHOOK_PATH + endpoint, secret);
    }

    @Override
    @Transactional(readOnly = true)
    public WebhookSettings webhook(long organizationId) {
        return profiles.settings(organizationId)
                .map(s -> new WebhookSettings(true, s.endpointId().toString(), WEBHOOK_PATH + s.endpointId(), null))
                .orElse(new WebhookSettings(false, null, null, null));
    }

    // ------------------------------------------------------------------ inbound vendor webhook

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> organizationFor(UUID endpointId) {
        return endpointId == null ? Optional.empty() : profiles.organizationForEndpoint(endpointId);
    }

    @Override
    public Outcome receive(UUID endpointId, byte[] body, String signature) {
        Optional<Long> orgId = organizationFor(endpointId);
        if (orgId.isEmpty()) {
            return Outcome.REJECTED;
        }
        long org = orgId.get();
        KycRepository.Settings settings = profiles.settings(org).orElse(null);
        if (settings == null
                || !KycWebhookSignature.verify(vault.decrypt(settings.secretEncrypted()), signature, body, clock.instant())) {
            return Outcome.REJECTED;
        }
        JsonNode event;
        try {
            event = json.readTree(body);
        } catch (JacksonException e) {
            throw new DomainException("KYC_WEBHOOK_INVALID", "The body is not valid JSON");
        }
        String eventId = text(event, "eventId");
        String customerRef = text(event, "customerRef");
        String verdict = text(event, "status");
        if (eventId == null || customerRef == null || verdict == null || eventId.length() > 120) {
            throw new DomainException("KYC_WEBHOOK_INVALID", "eventId, customerRef and status are required");
        }
        verdict = verdict.toUpperCase(Locale.ROOT);
        if (!List.of("VERIFIED", "REJECTED", "PENDING").contains(verdict)) {
            throw new DomainException("KYC_WEBHOOK_INVALID", "status must be VERIFIED, REJECTED or PENDING");
        }
        if (!profiles.recordWebhookEvent(org, eventId)) {
            return Outcome.DUPLICATE;
        }
        String provider = truncate(Optional.ofNullable(text(event, "provider")).orElse("vendor"), 40);
        String name = text(event, "fullName");
        ProfileCommand create = name == null ? null : new ProfileCommand(customerRef, party(text(event, "partyType")),
                name, text(event, "country"), date(text(event, "dateOfBirth")), text(event, "registrationNo"));
        return applyVerdict(org, eventId, customerRef, provider, text(event, "providerRef"), verdict,
                text(event, "reason"), create);
    }

    @Override
    public Outcome receiveSumsub(UUID endpointId, byte[] body, String digest, String algorithm) {
        Optional<Long> orgId = organizationFor(endpointId);
        if (orgId.isEmpty()) {
            return Outcome.REJECTED;
        }
        long org = orgId.get();
        KycRepository.Settings settings = profiles.settings(org).orElse(null);
        if (settings == null
                || !SumsubWebhook.verify(vault.decrypt(settings.secretEncrypted()), digest, algorithm, body)) {
            return Outcome.REJECTED;
        }
        JsonNode event;
        try {
            event = json.readTree(body);
        } catch (JacksonException e) {
            throw new DomainException("KYC_WEBHOOK_INVALID", "The body is not valid JSON");
        }
        String applicantId = text(event, "applicantId");
        String type = text(event, "type");
        String customerRef = text(event, "externalUserId");
        if (applicantId == null || type == null) {
            throw new DomainException("KYC_WEBHOOK_INVALID", "applicantId and type are required");
        }
        String createdAt = text(event, "createdAtMs");
        Instant created = sumsubTime(createdAt);
        if (created != null && created.isBefore(clock.instant().minus(Duration.ofDays(SumsubWebhook.MAX_AGE_DAYS)))) {
            log.info("Sumsub webhook {} for applicant {} is older than {} days; ignored", type, applicantId,
                    SumsubWebhook.MAX_AGE_DAYS);
            return Outcome.IGNORED;
        }
        JsonNode review = event.get("reviewResult");
        String answer = review == null ? null : text(review, "reviewAnswer");
        Optional<String> verdict = SumsubWebhook.verdict(type, answer, review == null ? null : text(review, "reviewRejectType"));
        if (verdict.isEmpty() || customerRef == null) {
            return Outcome.IGNORED;
        }
        if (!profiles.recordWebhookEvent(org, SumsubWebhook.eventKey(applicantId, type, createdAt))) {
            return Outcome.DUPLICATE;
        }
        String reason = null;
        if (review != null) {
            reason = Optional.ofNullable(text(review, "moderationComment")).orElse(text(review, "clientComment"));
            JsonNode labels = review.get("rejectLabels");
            if (labels != null && labels.isArray() && !labels.isEmpty()) {
                List<String> names = new java.util.ArrayList<>();
                labels.forEach(l -> names.add(l.asText()));
                reason = (reason == null ? "" : reason + " ") + "[" + String.join(", ", names) + "]";
            }
        }
        // Sumsub carries no name or date of birth: the customer must already have a KYC profile.
        return applyVerdict(org, SumsubWebhook.eventKey(applicantId, type, createdAt), customerRef,
                SumsubWebhook.PROVIDER, applicantId, verdict.get(), reason, null);
    }

    /** Sumsub's createdAtMs is UTC "yyyy-MM-dd HH:mm:ss.SSS"; null when absent or unreadable. */
    private static Instant sumsubTime(String value) {
        if (value == null) {
            return null;
        }
        try {
            return java.time.LocalDateTime.parse(value.trim().replace(' ', 'T')).toInstant(java.time.ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Applies a vendor verdict (VERIFIED, REJECTED or PENDING) to a customer; HIGH risk still needs EDD sign-off. */
    private Outcome applyVerdict(long org, String eventId, String customerRef, String provider, String providerRef,
                                 String verdict, String rawReason, ProfileCommand createIfMissing) {
        String actor = "provider:" + provider;
        Actor system = new Actor(0L, org, actor, "SYSTEM");
        Optional<KycProfile> found = profiles.findByCustomer(org, customerRef);
        if (found.isEmpty()) {
            if (createIfMissing == null) {
                log.info("KYC webhook {} for unknown customer and no fullName; ignored", eventId);
                return Outcome.IGNORED;
            }
            upsert(system, createIfMissing, null);
            found = profiles.findByCustomer(org, customerRef);
        }
        KycProfile p = found.orElseThrow();
        Instant now = clock.instant();
        KycProfile updated = p.withProvider(provider, truncate(providerRef, 120), verdict, now);
        String reason = truncate(rawReason, 1000);
        KycStatus to = p.status();
        String note = null;
        if (verdict.equals("REJECTED") && p.status() != KycStatus.REJECTED) {
            to = KycStatus.REJECTED;
            note = reason == null ? "Rejected by " + provider : reason;
        } else if (verdict.equals("VERIFIED") && p.status() != KycStatus.VERIFIED && p.status() != KycStatus.REJECTED) {
            if (p.riskLevel() == RiskLevel.HIGH) {
                to = KycStatus.PENDING;
                note = provider + " verified the identity; HIGH risk still needs enhanced due diligence sign-off";
            } else {
                to = KycStatus.VERIFIED;
                note = "Verified by " + provider;
            }
        }
        if (to != p.status()) {
            updated = updated.withStatus(to, actor, note, now);
        }
        KycProfile saved = profiles.update(updated);
        profiles.addEvent(org, p.id(), "PROVIDER_" + verdict, p.status(), saved.status(), actor,
                note != null ? note : reason);
        audit(system, AuditAction.KYC_DECISION, saved, null, Map.of("provider", provider, "verdict", verdict,
                "status", saved.status().name()));
        return Outcome.APPLIED;
    }

    // ------------------------------------------------------------------ monitoring (jobs)

    @Override
    public int expireDue() {
        Instant now = clock.instant();
        int n = 0;
        for (KycProfile p : profiles.dueForExpiry(now, 500)) {
            profiles.update(p.withStatus(KycStatus.EXPIRED, "system", "Periodic review is due", now));
            profiles.addEvent(p.organizationId(), p.id(), "EXPIRED", p.status(), KycStatus.EXPIRED, "system",
                    "Review was due " + p.nextReviewAt());
            n++;
        }
        return n;
    }

    @Override
    public int rescreenStale(int limit) {
        int n = 0;
        for (KycProfile p : profiles.staleScreening(clock.instant().minusSeconds(86_400), limit)) {
            applyRescreen(p, "system");
            n++;
        }
        return n;
    }

    /**
     * Screens again. A verified customer with a new sanctions or PEP match goes back to PENDING,
     * so the match is reviewed before the customer counts as verified again.
     */
    private KycProfile applyRescreen(KycProfile p, String actor) {
        Instant now = clock.instant();
        KycProfile screened = screen(p, now);
        boolean newMatch = (screened.sanctionsMatch() && !p.sanctionsMatch()) || (screened.pepMatch() && !p.pepMatch());
        if (newMatch && p.status() == KycStatus.VERIFIED) {
            screened = screened.withStatus(KycStatus.PENDING, null, null, now);
        }
        KycProfile saved = profiles.update(screened);
        if (newMatch || saved.riskLevel() != p.riskLevel()) {
            profiles.addEvent(p.organizationId(), p.id(), newMatch ? "RESCREEN_MATCH" : "RESCREENED", p.status(),
                    saved.status(), actor, "Risk " + p.riskLevel() + " -> " + saved.riskLevel() + reasons(saved));
        }
        return saved;
    }

    private KycProfile screen(KycProfile p, Instant now) {
        KycScreening.Result r = screening.screen(p.fullName(), p.country());
        RiskAssessment a = RiskAssessment.of(p.partyType(), p.country(), p.dateOfBirth() != null,
                p.registrationNo() != null, r.listsLoaded(), r.countryHighRisk(), r.sanctionsMatches(), r.pepMatches());
        return p.withScreening(a, now);
    }

    // ------------------------------------------------------------------ helpers

    private static ProfileCommand normalize(ProfileCommand c) {
        if (c == null || blank(c.customerRef()) || blank(c.fullName()) || c.partyType() == null) {
            throw new DomainException("KYC_INVALID", "customerRef, partyType and fullName are required");
        }
        String country = blank(c.country()) ? null : c.country().trim().toUpperCase(Locale.ROOT);
        if (country != null && !COUNTRY.matcher(country).matches()) {
            throw new DomainException("KYC_INVALID", "country must be an ISO 3166 alpha-2 code");
        }
        if (c.dateOfBirth() != null && (c.dateOfBirth().isAfter(LocalDate.now()) || c.dateOfBirth().getYear() < 1900)) {
            throw new DomainException("KYC_INVALID", "dateOfBirth is not plausible");
        }
        if (c.customerRef().strip().length() > 100 || c.fullName().strip().length() > 200) {
            throw new DomainException("KYC_INVALID", "customerRef max 100, fullName max 200 characters");
        }
        return new ProfileCommand(c.customerRef().strip(), c.partyType(), c.fullName().strip(), country,
                c.partyType() == PartyType.INDIVIDUAL ? c.dateOfBirth() : null,
                blank(c.registrationNo()) ? null : truncate(c.registrationNo().strip(), 60));
    }

    private static PartyType party(String v) {
        return "BUSINESS".equalsIgnoreCase(v) ? PartyType.BUSINESS : PartyType.INDIVIDUAL;
    }

    private static LocalDate date(String v) {
        try {
            return v == null ? null : LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText().trim();
    }

    private static String reasons(KycProfile p) {
        return p.riskReasons().isEmpty() ? "" : " (" + String.join(", ", p.riskReasons()) + ")";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private void audit(Actor actor, AuditAction action, KycProfile p, RequestContext context,
                       Map<String, String> details) {
        Map<String, String> d = new LinkedHashMap<>(details);
        d.put("customerRef", p.customerRef());
        auditTrail.record(new AuditEntry(p.organizationId(), actor.isSystem() ? null : actor.userId(), actor.email(),
                action, "KYC_PROFILE", String.valueOf(p.id()), AuditOutcome.SUCCESS,
                context == null ? null : context.ipAddress(), context == null ? null : context.userAgent(), d,
                clock.instant()));
    }
}
