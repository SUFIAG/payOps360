package com.payops.ops.adapter.input.web;

import com.payops.ops.application.port.input.EvidenceExportUseCase;
import com.payops.ops.application.port.input.EvidenceExportUseCase.EvidenceArchive;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** SOC 2 evidence package of the caller's own organisation (any tenant; OPS_MANAGE). */
@Tag(name = "Operations")
@RestController
@RequestMapping("/api/v1/ops/evidence")
@PreAuthorize("hasAuthority('OPS_MANAGE')")
@RequiredArgsConstructor
class EvidenceController {

    private final EvidenceExportUseCase evidence;

    @GetMapping
    ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthenticatedUser user,
                                  @RequestParam(required = false) Instant from,
                                  @RequestParam(required = false) Instant to, HttpServletRequest http) {
        ClientInfo info = ClientInfo.from(http);
        EvidenceArchive archive = evidence.export(user.actor(), from, to,
                new RequestContext(info.ipAddress(), info.userAgent()));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(archive.fileName()).build().toString())
                .header("X-Evidence-SHA256", archive.sha256())
                .body(archive.content());
    }
}
