package com.payops.identity.adapter.input.web;

import com.payops.identity.application.port.input.SsoAdministrationUseCase;
import com.payops.identity.application.port.input.SsoAdministrationUseCase.ConnectionTest;
import com.payops.identity.application.port.input.SsoAdministrationUseCase.IssuedScimToken;
import com.payops.identity.application.port.input.SsoAdministrationUseCase.SamlMetadataImport;
import com.payops.identity.application.port.input.SsoAdministrationUseCase.SsoSettingsView;
import com.payops.identity.application.port.input.SsoAdministrationUseCase.UpdateCommand;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.SsoProtocol;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The organisation's single sign-on (OIDC or SAML) set-up and SCIM token. The client secret is
 * write-only; the SCIM token is returned once, when issued.
 */
@Tag(name = "Organization")
@RestController
@RequestMapping("/api/v1/organization/sso")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('SSO_MANAGE')")
class SsoAdministrationController {

    private final SsoAdministrationUseCase sso;

    @GetMapping
    ApiResponse<SsoSettingsView> get(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(sso.settings(user.actor()));
    }

    @PutMapping
    ApiResponse<SsoSettingsView> update(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody SsoRequest request, HttpServletRequest http) {
        return ApiResponse.ok(sso.update(user.actor(), new UpdateCommand(request.protocol(), request.issuer(),
                request.clientId(), request.clientSecret(), request.emailDomains(),
                Boolean.TRUE.equals(request.enforced()), !Boolean.FALSE.equals(request.jitProvisioning()),
                request.defaultRole(), !Boolean.FALSE.equals(request.active()), request.samlIdpEntityId(),
                request.samlSsoUrl(), request.samlCertificates()), context(http)));
    }

    /** Parses pasted or uploaded IdP metadata XML into the SAML form fields; nothing is saved. */
    @PostMapping("/saml/metadata")
    ApiResponse<SamlMetadataImport> importSamlMetadata(@AuthenticationPrincipal AuthenticatedUser user,
                                                       @Valid @RequestBody MetadataRequest request) {
        return ApiResponse.ok(sso.importSamlMetadata(user.actor(), request.xml()));
    }

    @PostMapping("/test")
    ApiResponse<ConnectionTest> test(@AuthenticationPrincipal AuthenticatedUser user,
                                     @Valid @RequestBody(required = false) TestRequest request) {
        return ApiResponse.ok(sso.test(user.actor(), request == null ? null : request.issuer()));
    }

    @PostMapping("/scim-token")
    ApiResponse<IssuedScimToken> issueScimToken(@AuthenticationPrincipal AuthenticatedUser user,
                                                HttpServletRequest http) {
        return ApiResponse.ok(sso.issueScimToken(user.actor(), context(http)));
    }

    @DeleteMapping("/scim-token")
    ApiResponse<Void> revokeScimToken(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest http) {
        sso.revokeScimToken(user.actor(), context(http));
        return ApiResponse.ok(null);
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    /**
     * {@code protocol} defaults to OIDC. OIDC needs {@code issuer} and {@code clientId}
     * ({@code clientSecret} may be omitted to keep the stored secret); SAML needs
     * {@code samlIdpEntityId}, {@code samlSsoUrl} and one or two PEM {@code samlCertificates}.
     * {@code jitProvisioning} and {@code active} default to true, {@code defaultRole} to ANALYST.
     */
    record SsoRequest(SsoProtocol protocol,
                      @Size(max = 500) String issuer,
                      @Size(max = 255) String clientId,
                      @Size(max = 2000) String clientSecret,
                      @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 253) String> emailDomains,
                      Boolean enforced,
                      Boolean jitProvisioning,
                      Role defaultRole,
                      Boolean active,
                      @Size(max = 500) String samlIdpEntityId,
                      @Size(max = 1000) String samlSsoUrl,
                      @Size(max = 2) List<@Size(max = 20000) String> samlCertificates) {
    }

    record MetadataRequest(@NotBlank @Size(max = 500_000) String xml) {
    }

    record TestRequest(@Size(max = 500) String issuer) {
    }
}
