package com.example.timetoeat.global.auth.jwt;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * refresh 토큰을 서버 키로 암호화·복호화한다(AES-256-GCM, #653).
 * DB 에는 토큰 해시만 두면 원문을 되찾을 수 없다. 그런데 유예 중인 앞 토큰으로 온 갱신에는 그 기기의 지금 토큰을
 * 다시 줘야 한다(여러 탭이 같은 옛 쿠키로 동시에 갱신해도 한 토큰으로 모이게). 그래서 지금 토큰만 암호화해 둔다.
 * 키는 JWT 서명 비밀에서 HMAC 으로 따로 뽑는다. 서명 비밀이 새면 어차피 모든 토큰을 만들 수 있으므로 새 비밀을 두지 않는다.
 * 저장 형식: "v1." + base64url(IV 12바이트 + 암호문 + 태그 16바이트).
 */
final class RefreshTokenSealer {
    private static final String PREFIX = "v1.";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    RefreshTokenSealer(byte[] signingSecret) {
        this.key = new SecretKeySpec(derive(signingSecret), "AES");
    }

    private static byte[] derive(byte[] secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal("refresh-token-seal/v1".getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    String seal(String token) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(token.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array();
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 형식이 틀리거나 키가 달라 풀 수 없으면 빈 값. */
    Optional<String> open(String sealed) {
        if (sealed == null || !sealed.startsWith(PREFIX)) return Optional.empty();
        try {
            byte[] in = Base64.getUrlDecoder().decode(sealed.substring(PREFIX.length()));
            if (in.length <= IV_BYTES) return Optional.empty();
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            byte[] pt = c.doFinal(in, IV_BYTES, in.length - IV_BYTES);
            return Optional.of(new String(pt, StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
