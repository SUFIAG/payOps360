package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.domain.InvalidIsoMessageException;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A generated ISO 20022 document that fails schema validation is a server defect: 500 with code
 * ISO20022_INVALID (the global handler would answer 422). Applies to every module that emits ISO
 * 20022 through {@code SchemaValidationUseCase.requireValid}. Violation details are logged, never
 * returned.
 */
@Slf4j
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class Iso20022ErrorAdvice {

    @ExceptionHandler(InvalidIsoMessageException.class)
    ResponseEntity<ApiResponse<Void>> invalid(InvalidIsoMessageException ex) {
        log.error("ISO 20022 {} document failed schema validation: {}", ex.messageType(), ex.errors());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), null, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }
}
