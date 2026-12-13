package com.example.timetoeat.domain.merchant.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * 사업자등록번호(#805). 원문은 저장하지 않는다.
 * 서버 비밀값으로 만든 HMAC(같은 번호인지만 비교할 수 있고 되돌릴 수 없다)과 화면에 보일 끝 4자리만 남긴다.
 * 비밀값: app.owner.business-number-secret, 없으면 jwt.secret.
 */
@Component
public class BusinessNumber {

    private static final int[] WEIGHTS = {1, 3, 7, 1, 3, 7, 1, 3, 5};

    private final SecretKeySpec key;

    public BusinessNumber(@Value("${app.owner.business-number-secret:${jwt.secret}}") String secret) {
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** 숫자 10자리로 다듬는다(하이픈·공백 허용). 검증 숫자가 맞지 않으면 빈 값 */
    public static Optional<String> normalize(String raw) {
        if (raw == null) return Optional.empty();
        String digits = raw.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{10}")) return Optional.empty();
        return checksumOk(digits) ? Optional.of(digits) : Optional.empty();
    }

    static boolean checksumOk(String d) {
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += (d.charAt(i) - '0') * WEIGHTS[i];
        sum += ((d.charAt(8) - '0') * 5) / 10;
        return (10 - sum % 10) % 10 == d.charAt(9) - '0';
    }

    public String hash(String normalized) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(("owner-bn:" + normalized).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String last4(String normalized) {
        return normalized.substring(normalized.length() - 4);
    }
}
