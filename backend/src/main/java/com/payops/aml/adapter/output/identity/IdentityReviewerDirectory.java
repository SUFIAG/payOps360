package com.payops.aml.adapter.output.identity;

import com.payops.aml.application.port.output.ReviewerDirectory;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.Permission;
import com.payops.identity.domain.UserStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/** Resolves case assignees through the identity module's user repository port. */
@Component
@RequiredArgsConstructor
class IdentityReviewerDirectory implements ReviewerDirectory {

    private final UserRepository users;

    @Override
    public Optional<Reviewer> find(long organizationId, String email) {
        return users.findByEmail(email.trim().toLowerCase(Locale.ROOT))
                .filter(u -> u.organizationId() == organizationId)
                .filter(u -> u.status() == UserStatus.ACTIVE)
                .filter(u -> u.role().permissions().contains(Permission.AML_REVIEW))
                .map(u -> new Reviewer(u.id(), u.email()));
    }
}
