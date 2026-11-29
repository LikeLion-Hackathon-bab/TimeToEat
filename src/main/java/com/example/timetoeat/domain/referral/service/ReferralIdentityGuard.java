package com.example.timetoeat.domain.referral.service;

import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

/**
 * 카카오 계정 하나는 초대 코드를 한 번만 등록한다(탈퇴 뒤 재가입 포함, #354).
 * 카카오 회원 번호는 그대로 두지 않고 서버 비밀값으로 만든 HMAC 값만 남긴다. 값만으로는 누구인지 알 수 없다.
 */
@Component
public class ReferralIdentityGuard {

    static final int KEEP_DAYS = 365;

    private final EntityManager em;
    private final SecretKeySpec key;

    public ReferralIdentityGuard(EntityManager em,
                                 @Value("${app.referral.identity-secret:${jwt.secret}}") String secret) {
        this.em = em;
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /**
     * 이 회원의 카카오 계정으로 처음 등록하면 true. 이미 등록한 적 있으면 false.
     * 카카오 연결이 없는 회원(시연 회원)은 true. 호출한 트랜잭션이 롤백되면 기록도 함께 사라진다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(Long memberId, LocalDateTime now) {
        List<?> ids = em.createNativeQuery(
                        "SELECT provider_id FROM social_account WHERE member_id = :id AND registration_id = 'kakao'")
                .setParameter("id", memberId).getResultList();
        if (ids.isEmpty() || ids.get(0) == null) return true;
        int inserted = em.createNativeQuery(
                        "INSERT IGNORE INTO referral_identity(identity_hash, created_at) VALUES (:h, :t)")
                .setParameter("h", hash("kakao:" + ids.get(0)))
                .setParameter("t", now)
                .executeUpdate();
        return inserted == 1;
    }

    /** 오래된 기록 정리(정리 작업이 부른다) */
    @Transactional
    public int purgeBefore(LocalDateTime now) {
        return em.createNativeQuery("DELETE FROM referral_identity WHERE created_at < :t")
                .setParameter("t", now.minusDays(KEEP_DAYS))
                .executeUpdate();
    }

    String hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
