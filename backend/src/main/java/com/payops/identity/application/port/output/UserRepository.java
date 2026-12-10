package com.payops.identity.application.port.output;

import com.payops.identity.domain.User;
import com.payops.identity.domain.UserPreferences;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository {

    Optional<User> findByEmail(String email);

    Optional<User> findById(long id);

    /**
     * Loads the user and locks the row until the transaction ends. Sign-in flows use it so
     * that parallel sign-ins of one user run one after the other instead of failing with a
     * concurrent-update conflict, and so that failed attempts are never lost to a race.
     */
    Optional<User> findByEmailForUpdate(String email);

    /** As {@link #findByEmailForUpdate(String)}, by id. */
    Optional<User> findByIdForUpdate(long id);

    Optional<User> findByPublicId(long organizationId, UUID publicId);

    PageResult<User> findByOrganization(long organizationId, PageQuery page);

    boolean existsByEmail(String email);

    User save(User user);

    /** Display preferences, kept beside the aggregate because no business rule depends on them. */
    UserPreferences preferences(long userId);

    void savePreferences(long userId, UserPreferences preferences);

    /** Accounts that occupy a plan seat: every status except DISABLED. */
    long countSeats(long organizationId);

    /** Active users with the ADMIN role, so provisioning never removes the last one. */
    long countActiveAdmins(long organizationId);

    void delete(User user);
}
