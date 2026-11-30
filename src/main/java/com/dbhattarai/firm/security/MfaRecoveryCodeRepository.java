package com.dbhattarai.firm.security;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for hashed single-use MFA recovery codes.
 */
public interface MfaRecoveryCodeRepository extends JpaRepository<MfaRecoveryCode, Long> {

    List<MfaRecoveryCode> findByUserIdOrderByIdAsc(Long userId);

    long countByUserIdAndUsedAtIsNull(Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM MfaRecoveryCode c WHERE c.user.id = :userId")
    void deleteByUserId(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE MfaRecoveryCode c SET c.usedAt = :now "
         + "WHERE c.user.id = :userId AND c.codeHash = :codeHash AND c.usedAt IS NULL")
    int markUsedIfUnused(
        @Param("userId") Long userId,
        @Param("codeHash") String codeHash,
        @Param("now") Instant now
    );
}
