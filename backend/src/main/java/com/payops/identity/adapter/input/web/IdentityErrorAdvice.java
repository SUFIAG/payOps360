package com.payops.identity.adapter.input.web;

import com.payops.identity.domain.AccountAccessDeniedException;
import com.payops.identity.domain.IdentityProviderUnavailableException;
import com.payops.identity.domain.SsoNotConfiguredException;
import com.payops.identity.domain.SsoRequiredException;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.domain.DomainException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * HTTP statuses of the single sign-on errors. Runs before the global handler, which would map
 * these domain exceptions to 401 or 422.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class IdentityErrorAdvice {

    @ExceptionHandler({SsoRequiredException.class, AccountAccessDeniedException.class})
    ResponseEntity<ApiResponse<Void>> forbidden(DomainException ex) {
        return error(HttpStatus.FORBIDDEN, ex);
    }

    @ExceptionHandler(SsoNotConfiguredException.class)
    ResponseEntity<ApiResponse<Void>> notConfigured(SsoNotConfiguredException ex) {
        return error(HttpStatus.NOT_FOUND, ex);
    }

    @ExceptionHandler(IdentityProviderUnavailableException.class)
    ResponseEntity<ApiResponse<Void>> providerUnavailable(IdentityProviderUnavailableException ex) {
        return error(HttpStatus.BAD_GATEWAY, ex);
    }

    private static ResponseEntity<ApiResponse<Void>> error(HttpStatus status, DomainException ex) {
        return ResponseEntity.status(status).body(ApiResponse.fail(new ApiError(ex.code(), ex.getMessage(), null,
                MDC.get(CorrelationIdFilter.MDC_KEY))));
    }
}
