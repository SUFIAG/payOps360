package com.payops.identity.adapter.output.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface UserJpaRepository extends JpaRepository<UserEntity, Long> {

    Optional<UserEntity> findByEmailIgnoreCase(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where lower(u.email) = lower(:email)")
    Optional<UserEntity> lockByEmail(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id = :id")
    Optional<UserEntity> lockById(@Param("id") Long id);

    Optional<UserEntity> findByOrganizationIdAndPublicId(Long organizationId, UUID publicId);

    Page<UserEntity> findByOrganizationIdOrderByCreatedAtDesc(Long organizationId, Pageable pageable);

    boolean existsByEmailIgnoreCase(String email);

    /** Seats in use: every account that can sign in or is about to (disabled accounts free their seat). */
    @Query("select count(u) from UserEntity u where u.organizationId = :organizationId and u.status <> 'DISABLED'")
    long countSeats(@Param("organizationId") Long organizationId);

    @Query("select count(u) from UserEntity u where u.organizationId = :organizationId and u.role = 'ADMIN' and u.status = 'ACTIVE'")
    long countActiveAdmins(@Param("organizationId") Long organizationId);
}
