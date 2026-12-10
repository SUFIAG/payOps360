package com.payops.ops.adapter.input.web;

import com.payops.ops.application.port.input.PublicStatusUseCase;
import com.payops.ops.domain.PlatformStatus;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusUpdate;
import com.payops.shared.adapter.web.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Public platform status (no authentication; see SecurityConfig and RateLimitFilter). Only
 * public fields leave here: no probe details, no override reasons beyond their public text,
 * no operator identities.
 */
@Tag(name = "Status")
@RestController
@RequestMapping("/api/v1/public/status")
class PublicStatusController {

    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofSeconds(30)).cachePublic();

    private final PublicStatusUseCase status;
    private final String baseUrl;

    PublicStatusController(PublicStatusUseCase status, @Value("${payops.app.base-url:http://localhost:3417}") String baseUrl) {
        this.status = status;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    @GetMapping
    ResponseEntity<ApiResponse<PublicStatus>> current() {
        return ResponseEntity.ok().cacheControl(CACHE).body(ApiResponse.ok(PublicStatus.of(status.current())));
    }

    /** Atom 1.0 feed of incidents and maintenance (open and the last 14 days). {@code lang=ar} for Arabic text. */
    @GetMapping(value = "/feed", produces = "application/atom+xml")
    ResponseEntity<String> feed(@RequestParam(defaultValue = "en") String lang) {
        boolean arabic = "ar".equalsIgnoreCase(lang);
        PlatformStatus s = status.current();
        List<StatusIncident> items = new ArrayList<>();
        items.addAll(s.activeIncidents());
        items.addAll(s.maintenance());
        items.addAll(s.recent());
        items.sort(Comparator.comparing(StatusIncident::updatedAt).reversed());
        Instant updated = items.isEmpty() ? s.generatedAt() : items.get(0).updatedAt();
        String page = baseUrl + "/status";

        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<feed xmlns=\"http://www.w3.org/2005/Atom\" xml:lang=\"").append(arabic ? "ar" : "en").append("\">\n");
        xml.append("  <title>").append(arabic ? "حالة منصة PayOps360" : "PayOps360 platform status").append("</title>\n");
        xml.append("  <id>").append(xml(page)).append("</id>\n");
        xml.append("  <link rel=\"alternate\" type=\"text/html\" href=\"").append(xml(page)).append("\"/>\n");
        xml.append("  <updated>").append(updated).append("</updated>\n");
        xml.append("  <author><name>PayOps360</name></author>\n");
        for (StatusIncident i : items) {
            StatusUpdate last = i.updates().isEmpty() ? null : i.updates().get(i.updates().size() - 1);
            xml.append("  <entry>\n");
            xml.append("    <id>urn:uuid:").append(i.publicId()).append("</id>\n");
            xml.append("    <title>").append(xml("[" + i.state() + "] " + pick(arabic, i.titleEn(), i.titleAr())))
                    .append("</title>\n");
            xml.append("    <link rel=\"alternate\" type=\"text/html\" href=\"").append(xml(page + "#" + i.publicId()))
                    .append("\"/>\n");
            xml.append("    <published>").append(i.createdAt()).append("</published>\n");
            xml.append("    <updated>").append(i.updatedAt()).append("</updated>\n");
            xml.append("    <category term=\"").append(i.kind()).append("\"/>\n");
            if (last != null) {
                xml.append("    <summary type=\"text\">").append(xml(pick(arabic, last.bodyEn(), last.bodyAr())))
                        .append("</summary>\n");
            }
            xml.append("  </entry>\n");
        }
        xml.append("</feed>\n");
        return ResponseEntity.ok().cacheControl(CACHE).contentType(MediaType.parseMediaType("application/atom+xml;charset=UTF-8"))
                .body(xml.toString());
    }

    private static String pick(boolean arabic, String en, String ar) {
        return arabic && ar != null ? ar : en;
    }

    static String xml(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    // Drop control characters that XML 1.0 forbids.
                    if (c >= 0x20 || c == '\n' || c == '\r' || c == '\t') {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ public views

    record PublicStatus(String overall, Instant generatedAt, List<PublicComponent> components,
                        List<PublicIncident> activeIncidents, List<PublicIncident> maintenance,
                        List<PublicIncident> recent) {

        static PublicStatus of(PlatformStatus s) {
            return new PublicStatus(s.overall().name(), s.generatedAt(),
                    s.components().stream().map(PublicComponent::of).toList(),
                    s.activeIncidents().stream().map(PublicIncident::of).toList(),
                    s.maintenance().stream().map(PublicIncident::of).toList(),
                    s.recent().stream().map(PublicIncident::of).toList());
        }
    }

    record PublicComponent(String id, String status, boolean maintenance, String noteEn, String noteAr) {

        static PublicComponent of(PlatformStatus.ComponentState c) {
            return new PublicComponent(c.component().name(), c.status().name(), c.maintenance(),
                    c.override() == null ? null : c.override().reasonEn(),
                    c.override() == null ? null : c.override().reasonAr());
        }
    }

    record PublicIncident(UUID id, String kind, String state, String impact, String titleEn, String titleAr,
                          List<String> components, Instant scheduledStart, Instant scheduledEnd, Instant startedAt,
                          Instant resolvedAt, Instant updatedAt, List<PublicUpdate> updates) {

        static PublicIncident of(StatusIncident i) {
            List<PublicUpdate> timeline = new ArrayList<>(i.updates().stream().map(PublicUpdate::of).toList());
            timeline.sort(Comparator.comparing(PublicUpdate::createdAt).reversed());
            return new PublicIncident(i.publicId(), i.kind().name(), i.state().name(), i.impact().name(),
                    i.titleEn(), i.titleAr(), i.components().stream().map(Enum::name).toList(), i.scheduledStart(),
                    i.scheduledEnd(), i.startedAt(), i.resolvedAt(), i.updatedAt(), timeline);
        }
    }

    record PublicUpdate(String state, String bodyEn, String bodyAr, Instant createdAt) {

        static PublicUpdate of(StatusUpdate u) {
            return new PublicUpdate(u.state().name(), u.bodyEn(), u.bodyAr(), u.createdAt());
        }
    }
}
