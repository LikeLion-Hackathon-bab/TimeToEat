package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Optional;

/**
 * refresh 토큰 회전 유예 규칙.
 * 갱신 응답(Set-Cookie)이 새로고침·네트워크 끊김·배포로 브라우저에 닿지 못하면 쿠키에는 이전 토큰이 남는다.
 * 유예 시간 안에 그 토큰이 다시 오면 같은 기기로 보고, 그 기기의 지금 토큰을 다시 내준다.
 *
 * 유예 기록은 기기 행의 previous_token·previous_valid_until 열에 회전과 같은 트랜잭션으로 남긴다.
 * 예전에는 서버 메모리에 두어서 배포로 서버가 다시 뜨거나, 겹치기 배포 중 다른 서버로 재시도가 가면 사라졌다(#591).
 * 바로 앞 토큰 하나만 받는다. 두 번 전 토큰은 거절한다.
 */
@Component
public class RefreshRotationGrace {
    private final RefreshTokenRepository repository;
    private final long graceMillis;

    @Autowired
    public RefreshRotationGrace(RefreshTokenRepository repository,
                               @Value("${jwt.refresh-reuse-grace-ms:30000}") long graceMillis) {
        this.repository = repository;
        this.graceMillis = graceMillis;
    }

    /** 지금 회전하면 이전 토큰을 언제까지 받을지. 유예를 껐으면 null(이전 토큰을 남기지 않음). */
    public Date previousValidUntil(Date now) {
        return graceMillis > 0 ? new Date(now.getTime() + graceMillis) : null;
    }

    /** 쿠키 토큰이 행의 바로 앞 토큰일 때 어떻게 볼지. */
    public enum PreviousMatch {
        /** 바로 앞 토큰이 아니거나 유예를 껐다. */
        NONE,
        /** 유예 안: 같은 기기로 본다. */
        IN_GRACE,
        /** 유예가 지난 뒤 다시 왔다: 재사용으로 본다. */
        REPLAYED
    }

    /** 잠근 기기 행 기준으로 쿠키 토큰이 유예 중인 바로 앞 토큰인지, 유예가 지난 재사용인지 본다. */
    public PreviousMatch matchPrevious(RefreshToken row, String token, Date now) {
        Date until = row.getPreviousValidUntil();
        if (token == null || until == null || !row.isPrevious(token)) return PreviousMatch.NONE;
        if (until.after(now)) return graceMillis > 0 ? PreviousMatch.IN_GRACE : PreviousMatch.NONE;
        return PreviousMatch.REPLAYED;
    }

    /** 재인증 확인용(잠그지 않음). 유예 중인 이전 토큰이면 그 토큰이 회전되어 간 행 id. */
    public Optional<Long> successorRow(Long memberId, String token, long nowMillis) {
        if (graceMillis <= 0 || memberId == null || token == null) return Optional.empty();
        return repository.findByPreviousToken(token, new Date(nowMillis))
                .filter(rt -> memberId.equals(rt.getMemberId()) && rt.isPrevious(token))
                .map(RefreshToken::getId);
    }
}
