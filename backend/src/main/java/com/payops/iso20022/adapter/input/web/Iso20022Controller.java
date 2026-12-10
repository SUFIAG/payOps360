package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.application.port.input.Iso20022UseCase;
import com.payops.iso20022.application.port.input.SchemaValidationUseCase;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * ISO 20022 exports. Success responses are XML documents; errors use the usual JSON envelope
 * (the mappings declare no {@code produces}, so an {@code Accept: application/xml} client
 * still receives them). Every document is validated against its official XSD before it is
 * returned; a non-conforming document is a server defect and fails with 500 ISO20022_INVALID.
 */
@Tag(name = "ISO 20022")
@RestController
@RequiredArgsConstructor
class Iso20022Controller {

    private final Iso20022UseCase iso;
    private final SchemaValidationUseCase schemas;

    @GetMapping("/api/v1/payments/{reference}/iso20022/pacs002")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ResponseEntity<byte[]> pacs002(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String reference) {
        byte[] body = validated(SchemaValidationUseCase.PACS_002_001_10,
                Pacs002Writer.write(iso.paymentStatus(user.organizationId(), reference)));
        return xml(body, "pacs002-" + reference.replaceAll("[^A-Za-z0-9_-]", "") + ".xml");
    }

    @GetMapping("/api/v1/reports/iso20022/camt053")
    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    ResponseEntity<byte[]> camt053(@AuthenticationPrincipal AuthenticatedUser user,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                   @RequestParam(required = false) String currency,
                                   HttpServletRequest http) {
        ClientInfo info = ClientInfo.from(http);
        byte[] body = validated(SchemaValidationUseCase.CAMT_053_001_08,
                Camt053Writer.write(iso.bankStatements(user.actor(), from, to, currency,
                        new RequestContext(info.ipAddress(), info.userAgent()))));
        return xml(body, "camt053-" + from + "-" + to + ".xml");
    }

    private byte[] validated(String messageType, byte[] body) {
        // Throws InvalidIsoMessageException, logged and mapped to 500 ISO20022_INVALID by Iso20022ErrorAdvice.
        schemas.requireValid(messageType, new String(body, StandardCharsets.UTF_8));
        return body;
    }

    private static ResponseEntity<byte[]> xml(byte[] body, String fileName) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_XML)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
                .body(body);
    }
}
