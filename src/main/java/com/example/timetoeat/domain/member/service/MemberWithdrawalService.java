package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.dto.response.WithdrawalPreviewResponse;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.entity.MemberWithdrawal;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.entity.WithdrawalReason;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.repository.MemberWithdrawalRepository;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.demo.DemoAccounts;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 회원 탈퇴. 한 트랜잭션에서 개인정보를 지우고 상태를 WITHDRAWN 으로 바꾼다(중간에 실패하면 아무것도 바뀌지 않음).
 * 커밋 뒤에 다른 회원과 얽힌 활동 정리와 카카오 연결 끊기를 하고, 실패하면 {@link WithdrawalSweeper} 가 다시 한다.
 *
 * 재인증: 탈퇴 요청에 실린 refresh 쿠키의 기기 행이 최근 {@link #REAUTH_WINDOW} 안에 로그인한 것이어야 한다.
 * (행의 created_at 은 그 기기의 로그인 시각이고 토큰 회전으로 바뀌지 않는다.) 오래 켜 둔 기기를 다른 사람이 집어
 * 탈퇴시키는 일을 막는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemberWithdrawalService {
    public static final Duration REAUTH_WINDOW = Duration.ofMinutes(10);

    @PersistenceContext
    private EntityManager em;
    private final MemberJpaRepository members;
    private final RefreshTokenRepository sessions;
    private final MemberWithdrawalRepository withdrawals;
    private final WithdrawalDataEraser eraser;
    private final com.example.timetoeat.global.auth.jwt.RefreshRotationGrace rotationGrace;
    private final FriendDirectory friends;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 커밋 뒤 정리를 부르기 위한 이벤트 */
    public record Withdrawn(Long memberId) {}

    @Transactional(readOnly = true)
    public WithdrawalPreviewResponse preview(Long memberId, String refreshToken) {
        MemberEntity m = members.findById(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
        boolean demo = DemoAccounts.isDemoEmail(m.getEmail());
        return new WithdrawalPreviewResponse(
                !recentlyLoggedIn(memberId, refreshToken),
                demo,
                count("SELECT COUNT(*) FROM article WHERE author_id = :id", memberId),
                count("SELECT COUNT(*) FROM post WHERE member_id = :id AND status = 'OPEN'", memberId),
                count("SELECT COUNT(*) FROM participation pa JOIN post p ON p.id = pa.post_id WHERE pa.member_id = :id "
                        + "AND p.status <> 'COMPLETED' AND NOT EXISTS (SELECT 1 FROM confirmed_meeting c WHERE c.post_id = p.id)", memberId)
                        + count("SELECT COUNT(*) FROM post p WHERE p.member_id = :id AND p.status = 'CLOSED' "
                        + "AND NOT EXISTS (SELECT 1 FROM confirmed_meeting c WHERE c.post_id = p.id)", memberId)
                        + count("SELECT COUNT(*) FROM invitation i WHERE i.status IN ('PENDING','APPROVED') "
                        + "AND (i.inviter_id = :id OR i.invitee_id = :id) "
                        + "AND NOT EXISTS (SELECT 1 FROM confirmed_invitation_meeting c WHERE c.invitation_id = i.id) "
                        // 결과가 저장된 그룹 초대(#399)는 끝난 밥약이다
                        + "AND NOT EXISTS (SELECT 1 FROM invitation_group_member gm JOIN confirmed_invitation_group_meeting cg "
                        + "ON cg.group_id = gm.group_id WHERE gm.invitation_id = i.id)", memberId),
                count("SELECT COUNT(*) FROM confirmed_meeting c JOIN post p ON p.id = c.post_id WHERE p.meeting_at > :now "
                        + "AND (p.member_id = :id OR EXISTS (SELECT 1 FROM participation pa WHERE pa.post_id = p.id AND pa.member_id = :id))", memberId)
                        + count("SELECT COUNT(*) FROM confirmed_invitation_meeting c JOIN invitation i ON i.id = c.invitation_id "
                        + "WHERE c.meeting_at > :now AND (i.inviter_id = :id OR i.invitee_id = :id)", memberId),
                count("SELECT COUNT(*) FROM member_coupon WHERE member_id = :id AND used_at IS NULL", memberId),
                friends.friendIdsOf(memberId).size()
        );
    }

    /**
     * 탈퇴한다. 이미 탈퇴한 회원이면 아무것도 하지 않는다(토큰 필터가 먼저 401 로 막으므로 보통 여기까지 오지 않음).
     */
    @Transactional
    public void withdraw(Long memberId, String refreshToken, boolean confirmed, WithdrawalReason reason) {
        MemberEntity m = members.findByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
        if (m.getStatus() == MemberStatus.WITHDRAWN) return;
        if (DemoAccounts.isDemoEmail(m.getEmail())) throw new CustomException(MemberErrorCode.DEMO_ACCOUNT_CANNOT_WITHDRAW);
        if (!confirmed) throw new CustomException(MemberErrorCode.WITHDRAW_NOT_CONFIRMED);
        if (!recentlyLoggedIn(memberId, refreshToken)) throw new CustomException(MemberErrorCode.REAUTH_REQUIRED);

        String kakaoUserId = kakaoUserId(memberId);
        LocalDateTime now = LocalDateTime.now(clock);
        eraser.erase(memberId); // em.clear() 를 하므로 회원을 다시 읽는다
        MemberEntity fresh = members.findById(memberId).orElseThrow();
        fresh.withdraw(now);
        withdrawals.save(new MemberWithdrawal(memberId, reason == null ? null : reason.name(), now, kakaoUserId));
        events.publishEvent(new Withdrawn(memberId));
        log.info("회원 탈퇴 member={}", memberId);
    }

    private boolean recentlyLoggedIn(Long memberId, String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) return false;
        // 토큰 회전 직후(유예 중) 이전 토큰이 실린 요청도 같은 기기로 본다
        var row = sessions.findByToken(refreshToken).or(() -> rotationGrace
                .successorRow(memberId, refreshToken, System.currentTimeMillis())
                .flatMap(sessions::findById));
        return row
                .filter(rt -> memberId.equals(rt.getMemberId()))
                .filter(rt -> !rt.isRevoked() && !rt.isExpired())
                .map(RefreshToken::getCreatedAt)
                .map(at -> !at.isBefore(LocalDateTime.now(clock).minus(REAUTH_WINDOW)))
                .orElse(false);
    }

    private String kakaoUserId(Long memberId) {
        var rows = em.createNativeQuery("SELECT provider_id FROM social_account WHERE member_id = :id AND registration_id = 'kakao'")
                .setParameter("id", memberId).getResultList();
        return rows.isEmpty() ? null : String.valueOf(rows.get(0));
    }

    /** 표가 아직 없는 DB(마이그레이션 전)에서도 미리보기가 500 이 되지 않게 0 으로 센다. */
    private static final java.util.regex.Pattern TABLES = java.util.regex.Pattern.compile("(?:FROM|JOIN)\\s+([a-z_]+)");

    private long count(String sql, Long memberId) {
        var m = TABLES.matcher(sql);
        while (m.find()) if (!eraser.tableExists(m.group(1))) return 0;
        var q = em.createNativeQuery(sql).setParameter("id", memberId);
        if (sql.contains(":now")) q.setParameter("now", LocalDateTime.now(clock));
        return ((Number) q.getSingleResult()).longValue();
    }
}
