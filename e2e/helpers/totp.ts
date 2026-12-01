import { createHmac } from 'node:crypto';

const BASE32_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

/**
 * Decodes an RFC 4648 Base32 secret (ignoring spaces/padding) into raw bytes.
 */
export function decodeBase32(secret: string): Buffer {
  const normalized = secret.trim().toUpperCase().replace(/[=\s]/g, '');
  let buffer = 0;
  let bitsLeft = 0;
  const bytes: number[] = [];

  for (const ch of normalized) {
    const val = BASE32_ALPHABET.indexOf(ch);
    if (val < 0) {
      throw new Error(`Invalid Base32 character in TOTP secret: ${ch}`);
    }
    buffer = (buffer << 5) | val;
    bitsLeft += 5;
    if (bitsLeft >= 8) {
      bytes.push((buffer >> (bitsLeft - 8)) & 0xff);
      bitsLeft -= 8;
    }
  }

  return Buffer.from(bytes);
}

/**
 * Generates an RFC 6238 6-digit TOTP code (HMAC-SHA1, 30s period) matching TotpMfaService.java.
 */
export function generateTotpCode(base32Secret: string, epochSeconds = Math.floor(Date.now() / 1000)): string {
  const key = decodeBase32(base32Secret);
  const step = Math.floor(epochSeconds / 30);

  const counter = Buffer.alloc(8);
  counter.writeBigInt64BE(BigInt(step), 0);

  const hmac = createHmac('sha1', key).update(counter).digest();
  const offset = hmac[hmac.length - 1] & 0x0f;
  const binary =
    ((hmac[offset] & 0x7f) << 24) |
    ((hmac[offset + 1] & 0xff) << 16) |
    ((hmac[offset + 2] & 0xff) << 8) |
    (hmac[offset + 3] & 0xff);

  const otp = binary % 1_000_000;
  return String(otp).padStart(6, '0');
}
