package com.payops.identity.adapter.input.web;

import com.payops.identity.application.port.input.RegionalSettingsUseCase;
import com.payops.identity.application.port.input.RegionalSettingsUseCase.RegionalProfile;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organisation-wide regional defaults: base currency, time zone and default language.
 */
@Tag(name = "Organization")
@RestController
@RequestMapping("/api/v1/organization/settings")
@RequiredArgsConstructor
class OrganizationSettingsController {

    private final RegionalSettingsUseCase regional;

    @GetMapping
    ApiResponse<RegionalProfile> get(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(regional.profile(user.actor()));
    }

    @PutMapping
    @PreAuthorize("hasAuthority('USER_MANAGE')")
    ApiResponse<RegionalProfile> update(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody SettingsRequest request, HttpServletRequest http) {
        ClientInfo info = ClientInfo.from(http);
        return ApiResponse.ok(regional.updateOrganization(user.actor(), request.baseCurrency(), request.timeZone(),
                request.defaultLocale(), new RequestContext(info.ipAddress(), info.userAgent())));
    }

    record SettingsRequest(@NotBlank @Pattern(regexp = "^[A-Za-z]{3}$") String baseCurrency,
                           @NotBlank @Size(max = 64) String timeZone,
                           @NotBlank @Pattern(regexp = "^(en|ar)$") String defaultLocale) {
    }
}
