package com.payops.identity.adapter.input.web;

import com.payops.identity.application.port.input.AccountUseCase;
import com.payops.identity.application.port.input.MfaEnrollment;
import com.payops.identity.application.port.input.SessionView;
import com.payops.identity.application.port.input.RegionalSettingsUseCase;
import com.payops.identity.application.port.input.RegionalSettingsUseCase.RegionalProfile;
import com.payops.identity.application.port.input.UserView;
import com.payops.identity.domain.DisplayCalendar;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Self-service account security: profile, password, MFA and sessions.
 */
@Tag(name = "Account")
@RestController
@RequestMapping("/api/v1/account")
@RequiredArgsConstructor
class AccountController {

    private final AccountUseCase account;
    private final RegionalSettingsUseCase regional;

    @GetMapping("/me")
    ApiResponse<MeResponse> me(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(new MeResponse(account.me(user.actor()), account.organizationName(user.actor()),
                regional.profile(user.actor())));
    }

    @GetMapping("/preferences")
    ApiResponse<RegionalProfile> preferences(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(regional.profile(user.actor()));
    }

    @PutMapping("/preferences")
    ApiResponse<RegionalProfile> updatePreferences(@AuthenticationPrincipal AuthenticatedUser user,
                                                   @Valid @RequestBody PreferencesRequest request,
                                                   HttpServletRequest http) {
        return ApiResponse.ok(regional.updatePreferences(user.actor(), request.locale(), request.calendar(),
                context(http)));
    }

    @PostMapping("/password")
    ApiResponse<Void> changePassword(@AuthenticationPrincipal AuthenticatedUser user,
                                     @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest http) {
        account.changePassword(user.actor(), request.currentPassword(), request.newPassword(), user.sessionId(), context(http));
        return ApiResponse.ok(null);
    }

    @PostMapping("/mfa/enroll/start")
    ApiResponse<MfaEnrollment> startMfa(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody(required = false) StartMfaRequest request,
                                        HttpServletRequest http) {
        return ApiResponse.ok(account.beginMfaEnrollment(user.actor(), request == null ? null : request.password(),
                context(http)));
    }

    @PostMapping("/mfa/enroll/confirm")
    ApiResponse<RecoveryCodesResponse> confirmMfa(@AuthenticationPrincipal AuthenticatedUser user,
                                                  @Valid @RequestBody ConfirmMfaRequest request, HttpServletRequest http) {
        return ApiResponse.ok(new RecoveryCodesResponse(account.confirmMfaEnrollment(user.actor(), request.code(),
                request.emailCode(), context(http))));
    }

    @PostMapping("/mfa/disable")
    ApiResponse<Void> disableMfa(@AuthenticationPrincipal AuthenticatedUser user,
                                 @Valid @RequestBody DisableMfaRequest request, HttpServletRequest http) {
        account.disableMfa(user.actor(), request.password(), request.code(), context(http));
        return ApiResponse.ok(null);
    }

    @PostMapping("/mfa/recovery-codes")
    ApiResponse<RecoveryCodesResponse> regenerateRecoveryCodes(@AuthenticationPrincipal AuthenticatedUser user,
                                                               @Valid @RequestBody CodeRequest request,
                                                               HttpServletRequest http) {
        return ApiResponse.ok(new RecoveryCodesResponse(
                account.regenerateRecoveryCodes(user.actor(), request.code(), context(http))));
    }

    @GetMapping("/sessions")
    ApiResponse<List<SessionView>> sessions(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(account.sessions(user.actor(), user.sessionId()));
    }

    @DeleteMapping("/sessions/{sessionId}")
    ApiResponse<Void> revokeSession(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID sessionId,
                                    HttpServletRequest http) {
        account.revokeSession(user.actor(), sessionId, context(http));
        return ApiResponse.ok(null);
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record MeResponse(UserView user, String organizationName, RegionalProfile preferences) {
    }

    /** {@code locale} null or blank: follow the organisation's default language. */
    record PreferencesRequest(@Pattern(regexp = "^(en|ar)?$") String locale, @NotNull DisplayCalendar calendar) {
    }

    record ChangePasswordRequest(@NotBlank @Size(max = 200) String currentPassword,
                                 @NotBlank @Size(max = 200) String newPassword) {
    }

    record CodeRequest(@NotBlank @Size(max = 32) String code) {
    }

    record StartMfaRequest(@Size(max = 200) String password) {
    }

    record ConfirmMfaRequest(@NotBlank @Size(max = 32) String code, @Size(max = 20) String emailCode) {
    }

    record DisableMfaRequest(@NotBlank @Size(max = 200) String password, @NotBlank @Size(max = 32) String code) {
    }

    record RecoveryCodesResponse(List<String> recoveryCodes) {
    }
}
