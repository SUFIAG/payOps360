package com.payops.identity.adapter.input.web;

import com.payops.identity.application.port.input.ApiKeyUseCase;
import com.payops.identity.application.port.input.ApiKeyUseCase.ApiKeyView;
import com.payops.identity.application.port.input.ApiKeyUseCase.CreatedApiKey;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** API keys for the merchant's own servers. The raw key is returned once, on creation. */
@Tag(name = "Developer")
@RestController
@RequestMapping("/api/v1/developer/api-keys")
@RequiredArgsConstructor
class ApiKeyController {

    private final ApiKeyUseCase apiKeys;

    @GetMapping
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<List<ApiKeyView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(apiKeys.list(user.organizationId()));
    }

    @GetMapping("/scopes")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<List<String>> scopes() {
        return ApiResponse.ok(apiKeys.grantableScopes());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<CreatedApiKey> create(@AuthenticationPrincipal AuthenticatedUser user,
                                      @Valid @RequestBody CreateRequest request, HttpServletRequest http) {
        return ApiResponse.ok(apiKeys.create(user.actor(), request.name(), request.scopes(), request.expiresInDays(),
                context(http)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<Boolean> revoke(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id, HttpServletRequest http) {
        apiKeys.revoke(user.actor(), id, context(http));
        return ApiResponse.ok(true);
    }

    record CreateRequest(@NotBlank @Size(max = 80) String name, @NotEmpty @Size(max = 20) List<String> scopes,
                         @Min(1) @Max(730) Integer expiresInDays) {
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }
}
