package com.payops.identity.adapter.input.scim;

import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.QuotaExceededException;
import com.payops.shared.domain.RateLimitExceededException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders every error of the SCIM endpoints in the SCIM error schema with
 * {@code application/scim+json}, instead of the API's usual envelope.
 */
@Slf4j
@RestControllerAdvice(assignableTypes = ScimController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ScimErrorAdvice {

    private static final MediaType SCIM_JSON = MediaType.parseMediaType(ScimProtocol.MEDIA_TYPE);

    @ExceptionHandler(ScimException.class)
    ResponseEntity<Object> scim(ScimException ex) {
        return error(ex.status(), ex.scimType(), ex.getMessage());
    }

    /** The plan has no free seat. SCIM has no 402, so this is a 403 with an explanation. */
    @ExceptionHandler(QuotaExceededException.class)
    ResponseEntity<Object> quota(QuotaExceededException ex) {
        return error(403, null, ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<Object> conflict(ConflictException ex) {
        return error(409, "uniqueness", ex.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<Object> notFound(NotFoundException ex) {
        return error(404, null, "Resource not found");
    }

    @ExceptionHandler(DomainException.class)
    ResponseEntity<Object> invalid(DomainException ex) {
        return error(400, "invalidValue", ex.getMessage());
    }

    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<Object> rateLimited(RateLimitExceededException ex) {
        return ResponseEntity.status(429).contentType(SCIM_JSON)
                .header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .body(body(429, null, "Too many requests"));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            IllegalArgumentException.class})
    ResponseEntity<Object> malformed(Exception ex) {
        return error(400, "invalidSyntax", "The request is malformed");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception ex) {
        log.error("Unhandled SCIM error", ex);
        return error(500, null, "An unexpected error occurred");
    }

    private static ResponseEntity<Object> error(int status, String scimType, String detail) {
        return ResponseEntity.status(status).contentType(SCIM_JSON).body(body(status, scimType, detail));
    }

    static Map<String, Object> body(int status, String scimType, String detail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ScimProtocol.ERROR_SCHEMA));
        body.put("status", String.valueOf(status));
        if (scimType != null) {
            body.put("scimType", scimType);
        }
        body.put("detail", detail);
        return body;
    }
}
