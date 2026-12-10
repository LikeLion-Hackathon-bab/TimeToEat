package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.global.auth.jwt.RefreshRotationGrace;
import com.example.timetoeat.global.util.Sha256;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 재인증 확인. 요청의 refresh 쿠키 기기 행이 최근 {@link #REAUTH_WINDOW} 안에 로그인한 것이어야 한다.
 * 탈퇴({@code MemberWithdrawalService})와 내 정보 내려받기가 함께 쓴다.
 * 행의 created_at 은 그 기기의 로그인 시각이고 토큰 회전으로 바뀌지 않는다.
 * 회전 직후(유예 중) 이전 토큰이 실린 요청도 같은 기기로 본다.
 */
@Component
@RequiredArgsConstructor
public class RecentLoginVerifier {
    public static final Duration REAUTH_WINDOW = Duration.ofMinutes(10);

    private final JdbcTemplate jdbc;
    private final RefreshRotationGrace rotationGrace;
    private final Clock clock;

    private record Session(Long memberId, boolean revoked, Timestamp expiredAt, LocalDateTime createdAt) {}

    public boolean recentlyLoggedIn(Long memberId, String refreshToken) {
        if (memberId == null || refreshToken == null || refreshToken.isBlank()) return false;
        long nowMillis = clock.millis();
        // 원문이 있는 행은 원문으로, 해시만 있는 행은 해시로 찾는다(#653). OR 한 문장은 색인을 못 써 둘로 나눈다
        Optional<Session> row = find("token = ?", refreshToken)
                .or(() -> find("token_hash = ? AND token IS NULL", Sha256.hex(refreshToken)))
                .or(() -> rotationGrace.successorRow(memberId, refreshToken, nowMillis).flatMap(id -> find("id = ?", id)));
        return row
                .filter(s -> memberId.equals(s.memberId()))
                .filter(s -> !s.revoked() && s.expiredAt() != null && s.expiredAt().getTime() > nowMillis)
                .map(s -> s.createdAt() != null && !s.createdAt().isBefore(LocalDateTime.now(clock).minus(REAUTH_WINDOW)))
                .orElse(false);
    }

    private Optional<Session> find(String where, Object... args) {
        List<Session> rows = jdbc.query(
                "SELECT member_id, revoked, expired_at, created_at FROM refresh_token WHERE " + where,
                (rs, i) -> new Session(rs.getLong("member_id"), rs.getBoolean("revoked"),
                        rs.getTimestamp("expired_at"), rs.getObject("created_at", LocalDateTime.class)),
                args);
        return rows.stream().findFirst();
    }
}
