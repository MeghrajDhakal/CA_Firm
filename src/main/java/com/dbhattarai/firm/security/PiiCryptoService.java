package com.dbhattarai.firm.security;

import jakarta.annotation.PostConstruct;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Provides versioned AES-256-GCM field/file encryption at rest and independent HMAC-SHA256
 * blind indexing. Always encrypts string inputs unconditionally (never skipping strings that
 * happen to start with a version prefix) and prefixes vault binary blobs with their active
 * key version so key rotation never breaks previously encrypted documents.
 */
@Service
public class PiiCryptoService {

    public static final String CIPHERTEXT_PREFIX = "v1:";
    private static final byte[] BLOB_MAGIC = new byte[]{'D', 'B', 'E', 'N', 'C', 0};
    private static final Pattern VERSIONED_PREFIX_PATTERN = Pattern.compile("^(v\\d+):(.*)$", Pattern.DOTALL);
    private static final String AES_GCM_TRANSFORM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private static volatile PiiCryptoService activeInstance;

    private final String activeKeyVersion;
    private final Map<String, SecretKey> keyRing;
    private final SecretKey activeAesKey;
    private final SecretKey hmacKey;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public PiiCryptoService(
            @Value("${app.security.pii-encryption-key:}") String base64Key,
            @Value("${app.security.pii-key-ring:}") String keyRingSpec,
            @Value("${app.security.active-key-version:v1}") String activeKeyVersion,
            @Value("${app.security.hmac-pepper:}") String hmacPepper,
            @Value("${app.security.allow-default-dev-key:false}") boolean allowDefaultDevKey) {
        this.activeKeyVersion = (activeKeyVersion == null || activeKeyVersion.isBlank())
                ? "v1"
                : activeKeyVersion.trim();
        Map<String, SecretKey> resolvedRing = resolveKeyRing(
                base64Key, keyRingSpec, this.activeKeyVersion, allowDefaultDevKey);
        this.keyRing = Collections.unmodifiableMap(resolvedRing);
        this.activeAesKey = resolvedRing.get(this.activeKeyVersion);
        if (this.activeAesKey == null) {
            throw new IllegalStateException(
                    "Active encryption key version '" + this.activeKeyVersion + "' is missing from key ring.");
        }
        this.hmacKey = new SecretKeySpec(resolveHmacKey(hmacPepper, allowDefaultDevKey), "HmacSHA256");
    }

    @PostConstruct
    void registerActiveInstance() {
        activeInstance = this;
    }

    public static PiiCryptoService getActiveInstance() {
        return activeInstance;
    }

    public String getActiveKeyVersion() {
        return activeKeyVersion;
    }

    /**
     * Returns configured key version labels (never raw key material) in sorted order.
     */
    public List<String> getKeyRingVersions() {
        return keyRing.keySet().stream().sorted().toList();
    }

    /**
     * Always encrypts the supplied plaintext string under the active AES-256-GCM key,
     * regardless of its contents (never skips inputs that start with e.g. {@code v1:}).
     */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        byte[] encrypted = encryptBytes(plaintext.getBytes(StandardCharsets.UTF_8));
        return activeKeyVersion + ":" + Base64.getEncoder().encodeToString(encrypted);
    }

    public String decrypt(String storedValue) {
        if (storedValue == null) {
            return null;
        }
        Matcher matcher = VERSIONED_PREFIX_PATTERN.matcher(storedValue);
        if (!matcher.matches()) {
            // Legacy pre-V2 plaintext row compatibility
            return storedValue;
        }
        String keyVersion = matcher.group(1);
        SecretKey key = keyRing.get(keyVersion);
        if (key == null) {
            throw new IllegalStateException(
                    "No decryption key configured in key ring for version: " + keyVersion);
        }
        byte[] decoded = Base64.getDecoder().decode(matcher.group(2));
        byte[] plaintext = decryptBytesWithKey(decoded, key);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    public String rotateCiphertext(String storedValue) {
        if (storedValue == null) {
            return null;
        }
        String plaintext = decrypt(storedValue);
        return encrypt(plaintext);
    }

    public boolean needsReencryption(String storedValue) {
        if (storedValue == null) {
            return false;
        }
        return !storedValue.startsWith(activeKeyVersion + ":");
    }

    public byte[] encryptBytes(byte[] plaintextBytes) {
        Objects.requireNonNull(plaintextBytes, "plaintextBytes must not be null");
        byte[] iv = new byte[GCM_IV_LENGTH];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, activeAesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintextBytes);
            ByteBuffer buffer = ByteBuffer.allocate(iv.length + ciphertext.length);
            buffer.put(iv);
            buffer.put(ciphertext);
            return buffer.array();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt PII payload", ex);
        }
    }

    /**
     * Encrypts binary vault blobs prefixed with {@code DBENC\0<verLen><version>} so rotated keys
     * continue decrypting older files cleanly.
     */
    public byte[] encryptVersionedBlob(byte[] plaintextBytes) {
        byte[] versionBytes = activeKeyVersion.getBytes(StandardCharsets.UTF_8);
        if (versionBytes.length == 0 || versionBytes.length > 127) {
            throw new IllegalStateException("Invalid encryption key version length");
        }
        byte[] encryptedPayload = encryptBytes(plaintextBytes);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(
                BLOB_MAGIC.length + 1 + versionBytes.length + encryptedPayload.length)) {
            out.write(BLOB_MAGIC);
            out.write(versionBytes.length);
            out.write(versionBytes);
            out.write(encryptedPayload);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize versioned vault blob", ex);
        }
    }

    /**
     * Decrypts a versioned vault blob using its tagged key version, falling back gracefully for
     * legacy untagged blobs by trying {@code v1} and any configured ring keys.
     */
    public byte[] decryptVersionedBlob(byte[] storedBytes) {
        Objects.requireNonNull(storedBytes, "storedBytes must not be null");
        if (hasBlobMagic(storedBytes)) {
            if (storedBytes.length <= BLOB_MAGIC.length + 2) {
                throw new IllegalArgumentException("Corrupt versioned vault blob header");
            }
            int versionLen = storedBytes[BLOB_MAGIC.length] & 0xFF;
            int headerLen = BLOB_MAGIC.length + 1 + versionLen;
            if (versionLen == 0 || storedBytes.length <= headerLen + GCM_IV_LENGTH) {
                throw new IllegalArgumentException("Invalid versioned vault blob payload");
            }
            String keyVersion = new String(
                    storedBytes, BLOB_MAGIC.length + 1, versionLen, StandardCharsets.UTF_8);
            SecretKey key = keyRing.get(keyVersion);
            if (key == null) {
                throw new IllegalStateException(
                        "No decryption key configured in key ring for blob version: " + keyVersion);
            }
            byte[] payload = Arrays.copyOfRange(storedBytes, headerLen, storedBytes.length);
            return decryptBytesWithKey(payload, key);
        }

        // Legacy untagged blob fallback: try v1 first, then remaining ring keys
        SecretKey v1Key = keyRing.get("v1");
        if (v1Key != null) {
            try {
                return decryptBytesWithKey(storedBytes, v1Key);
            } catch (IllegalStateException ignored) {
                // Try remaining keys in keyRing below
            }
        }
        for (Map.Entry<String, SecretKey> entry : keyRing.entrySet()) {
            if ("v1".equals(entry.getKey())) {
                continue;
            }
            try {
                return decryptBytesWithKey(storedBytes, entry.getValue());
            } catch (IllegalStateException ignored) {
                // Try next key
            }
        }
        throw new IllegalStateException("Failed to decrypt legacy vault blob with configured keys");
    }

    /**
     * Inspects a versioned vault blob header and returns its embedded key version if valid.
     */
    public Optional<String> extractBlobKeyVersion(byte[] storedBytes) {
        if (storedBytes == null || !hasBlobMagic(storedBytes) || storedBytes.length <= BLOB_MAGIC.length + 2) {
            return Optional.empty();
        }
        int versionLen = storedBytes[BLOB_MAGIC.length] & 0xFF;
        int headerLen = BLOB_MAGIC.length + 1 + versionLen;
        if (versionLen == 0 || storedBytes.length <= headerLen + GCM_IV_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(new String(storedBytes, BLOB_MAGIC.length + 1, versionLen, StandardCharsets.UTF_8));
    }

    /**
     * Returns {@code true} if the vault blob is legacy-untagged or encrypted under a non-active key version.
     */
    public boolean blobNeedsReencryption(byte[] storedBytes) {
        if (storedBytes == null) {
            return false;
        }
        return !extractBlobKeyVersion(storedBytes)
                .map(activeKeyVersion::equals)
                .orElse(false);
    }

    public byte[] decryptBytes(byte[] ivAndCiphertext) {
        return decryptBytesWithKey(ivAndCiphertext, activeAesKey);
    }

    private static boolean hasBlobMagic(byte[] data) {
        if (data.length < BLOB_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < BLOB_MAGIC.length; i++) {
            if (data[i] != BLOB_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    private byte[] decryptBytesWithKey(byte[] ivAndCiphertext, SecretKey key) {
        Objects.requireNonNull(ivAndCiphertext, "ivAndCiphertext must not be null");
        if (ivAndCiphertext.length <= GCM_IV_LENGTH) {
            throw new IllegalArgumentException("Invalid encrypted payload length");
        }
        byte[] iv = new byte[GCM_IV_LENGTH];
        byte[] ciphertext = new byte[ivAndCiphertext.length - GCM_IV_LENGTH];
        System.arraycopy(ivAndCiphertext, 0, iv, 0, GCM_IV_LENGTH);
        System.arraycopy(ivAndCiphertext, GCM_IV_LENGTH, ciphertext, 0, ciphertext.length);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to decrypt PII payload", ex);
        }
    }

    public String hmacSha256(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            byte[] digest = mac.doFinal(value.trim().toUpperCase().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 blind index", ex);
        }
    }

    public static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static Map<String, SecretKey> resolveKeyRing(
            String base64Key,
            String keyRingSpec,
            String activeVersion,
            boolean allowDefaultDevKey) {
        Map<String, SecretKey> ring = new HashMap<>();

        if (keyRingSpec != null && !keyRingSpec.isBlank()) {
            for (String entry : keyRingSpec.split(",")) {
                String trimmed = entry.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                int colon = trimmed.indexOf(':');
                if (colon <= 0) {
                    throw new IllegalStateException(
                            "Invalid entry in app.security.pii-key-ring; expected <version>:<base64Key>");
                }
                String version = trimmed.substring(0, colon).trim();
                byte[] decoded = decodeAes256Key(trimmed.substring(colon + 1), version);
                ring.put(version, new SecretKeySpec(decoded, "AES"));
            }
        }

        if (base64Key != null && !base64Key.isBlank()) {
            byte[] decoded = decodeAes256Key(base64Key, activeVersion);
            ring.putIfAbsent(activeVersion, new SecretKeySpec(decoded, "AES"));
        }

        if (ring.isEmpty()) {
            if (!allowDefaultDevKey) {
                throw new IllegalStateException(
                        "APP_PII_ENCRYPTION_KEY (or APP_PII_KEY_RING) must be configured in non-dev environments.");
            }
            ring.put(activeVersion, new SecretKeySpec(
                    deriveKeyMaterial("dbhattarai-dev-pii-encryption-key-v1"), "AES"));
        }

        return ring;
    }

    private static byte[] decodeAes256Key(String base64Key, String label) {
        byte[] decoded = Base64.getDecoder().decode(base64Key.trim());
        if (decoded.length != 32) {
            throw new IllegalStateException(
                    "Encryption key '" + label + "' must decode to exactly 32 bytes (256 bits).");
        }
        return decoded;
    }

    private static byte[] resolveHmacKey(String hmacPepper, boolean allowDefaultDevKey) {
        if (hmacPepper == null || hmacPepper.isBlank()) {
            if (!allowDefaultDevKey) {
                throw new IllegalStateException(
                        "APP_HMAC_PEPPER must be configured independently of the AES key in non-dev environments.");
            }
            return deriveKeyMaterial("dbhattarai-dev-hmac-pepper-v1");
        }
        return deriveKeyMaterial(hmacPepper.trim());
    }

    private static byte[] deriveKeyMaterial(String seed) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to derive key material", ex);
        }
    }
}
