package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generates and atomically consumes salted/peppered single-use MFA recovery codes.
 * Plaintext codes are returned once at generation time and never persisted or logged.
 */
@Service
public class MfaRecoveryCodeService {

    public static final int RECOVERY_CODE_COUNT = 10;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_CHAR_LENGTH = 10;

    private final MfaRecoveryCodeRepository recoveryCodeRepository;
    private final PiiCryptoService piiCryptoService;
    private final SecureRandom secureRandom = new SecureRandom();

    public MfaRecoveryCodeService(
            MfaRecoveryCodeRepository recoveryCodeRepository,
            PiiCryptoService piiCryptoService) {
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.piiCryptoService = piiCryptoService;
    }

    /**
     * Replaces all existing recovery codes for {@code user} with 10 newly generated CSPRNG codes
     * formatted as {@code XXXXX-XXXXX}. Stores only per-user peppered HMAC-SHA256 digests.
     */
    @Transactional
    public List<String> generateAndReplaceCodes(User user) {
        recoveryCodeRepository.deleteByUserId(user.getId());
        List<String> plaintextCodes = new ArrayList<>(RECOVERY_CODE_COUNT);
        List<MfaRecoveryCode> entities = new ArrayList<>(RECOVERY_CODE_COUNT);

        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            String formatted = randomFormattedCode();
            String digest = hashForUser(user.getId(), formatted);
            plaintextCodes.add(formatted);
            entities.add(new MfaRecoveryCode(user, digest));
        }

        recoveryCodeRepository.saveAll(entities);
        return plaintextCodes;
    }

    @Transactional
    public void revokeAllCodes(Long userId) {
        recoveryCodeRepository.deleteByUserId(userId);
    }

    /**
     * Atomically consumes a single-use recovery code if unused; returns true only once.
     */
    @Transactional
    public boolean consumeRecoveryCode(User user, String rawInput) {
        if (user == null || user.getId() == null || rawInput == null) {
            return false;
        }
        String normalized = normalizeInput(rawInput);
        if (normalized.length() != CODE_CHAR_LENGTH) {
            return false;
        }
        String hash = hashForUser(user.getId(), normalized);
        int updated = recoveryCodeRepository.markUsedIfUnused(user.getId(), hash, Instant.now());
        return updated == 1;
    }

    private String hashForUser(Long userId, String code) {
        String normalized = normalizeInput(code);
        return piiCryptoService.hmacSha256("mfa-recovery:" + userId + ":" + normalized);
    }

    private String randomFormattedCode() {
        StringBuilder raw = new StringBuilder(CODE_CHAR_LENGTH);
        for (int i = 0; i < CODE_CHAR_LENGTH; i++) {
            int idx = secureRandom.nextInt(CODE_ALPHABET.length());
            raw.append(CODE_ALPHABET.charAt(idx));
        }
        return raw.substring(0, 5) + "-" + raw.substring(5);
    }

    private static String normalizeInput(String rawInput) {
        return rawInput.replaceAll("[\\s-]+", "").trim().toUpperCase(Locale.ROOT);
    }
}
