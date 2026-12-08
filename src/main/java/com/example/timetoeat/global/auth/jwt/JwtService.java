package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.service.MemberService;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.error.GlobalErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static com.example.timetoeat.global.auth.jwt.JwtProvider.BEARER_PREFIX;

@Slf4j
@RequiredArgsConstructor
@Service
public class JwtService {
    private final JwtProvider jwtProvider;
    private final RefreshTokenRepository refreshTokenRepository;
    private final MemberService memberService;
    private final RefreshRotationGrace rotationGrace;
    private final Clock clock;
    /** 시연 기간. 시연 회원의 refresh 는 시연이 닫히면 거절한다(리뷰 D1). 없으면 닫힘으로 본다. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.timetoeat.global.auth.demo.DemoLoginWindow demoWindow;
    /**
     * 로그인 한 번(기기 행 생성)부터 refresh 로 이어 쓸 수 있는 최대 일수. refresh 토큰은 갱신할 때마다 7일씩 늘어나서
     * 이 상한이 없으면 훔친 쿠키 하나로 영원히 로그인이 이어진다. 넘으면 행을 지우고 다시 로그인하게 한다.
     */
    @org.springframework.beans.factory.annotation.Value("${jwt.refresh-absolute-lifetime-days:30}")
    private long absoluteLifetimeDays = 30;

    @Transactional
    public TokenDto doTokenGenerationProcess(CustomOauth2User principal) {
        return issueForMember(principal.getMemberId());
    }

    /** 한 회원이 동시에 로그인해 둘 수 있는 기기 수. 넘으면 오래 안 쓴 기기부터 로그아웃된다(푸시 토큰 상한과 같음). */
    static final int MAX_SESSIONS_PER_MEMBER = 10;

    /**
     * 로그인 성공 처리(OAuth·시연 로그인 공통): access/refresh 발급 후 refresh 를 이 기기의 새 행으로 저장.
     * 예전에는 회원당 한 행을 덮어써서, 같은 계정으로 다른 기기에서 로그인하면 앞 기기가 access 만료 뒤 로그아웃됐다.
     */
    @Transactional
    public TokenDto issueForMember(Long memberId) {
        MemberEntity memberEntity = memberService.getById(memberId);
        // 같은 회원 로그인은 여기서 차례로 처리된다. 뒤의 만료 삭제·저장·상한 정리가 겹치지 않는다.
        // 세션 번호는 잠금 읽기로 가져온다. 모든 기기 로그아웃과 겹치면 그쪽이 커밋한 뒤의 번호다.
        // (회원 엔티티는 앞서 읽은 스냅숏일 수 있어 그 값을 쓰지 않는다)
        Integer lockedVersion = refreshTokenRepository.lockSessionVersion(memberId);
        int sessionVersion = lockedVersion != null ? lockedVersion : memberEntity.getSessionVersion();

        Date now = Date.from(clock.instant());
        TokenDto tokenDto = jwtProvider.issueToken(memberEntity, now, sessionVersion);
        Date refreshExp = jwtProvider.getRefreshTokenExpiration(now);

        refreshTokenRepository.deleteExpiredByMemberId(memberId, now);
        refreshTokenRepository.save(RefreshToken.create(memberId, tokenDto.getRefreshToken(), refreshExp));
        List<RefreshToken> sessions = refreshTokenRepository.findAllByMemberIdOrderByUpdatedAtDescIdDesc(memberId);
        if (sessions.size() > MAX_SESSIONS_PER_MEMBER) {
            refreshTokenRepository.deleteAllInBatch(sessions.subList(MAX_SESSIONS_PER_MEMBER, sessions.size()));
        }

        return tokenDto;
    }

    /** 시연이 닫혀 refresh 를 거절할 때. 토큰 삭제는 커밋해야 하므로 이 예외에는 롤백하지 않는다(TX-1). */
    static class DemoRefreshClosedException extends CustomException {
        DemoRefreshClosedException() { super(GlobalErrorCode.INVALID_REFRESH_TOKEN); }
    }

    /** 기기 세션이 절대 수명을 넘었을 때. 행 삭제를 커밋해야 하므로 롤백하지 않는다. */
    static class SessionTooOldException extends CustomException {
        SessionTooOldException() { super(GlobalErrorCode.INVALID_REFRESH_TOKEN); }
    }

    /** 회전된 토큰이 유예 뒤에 다시 왔을 때. 그 기기 행 삭제를 커밋해야 하므로 롤백하지 않는다. */
    static class RefreshReuseDetectedException extends CustomException {
        RefreshReuseDetectedException() { super(GlobalErrorCode.INVALID_REFRESH_TOKEN); }
    }

    static class InactiveMemberException extends CustomException {
        InactiveMemberException(com.example.timetoeat.domain.member.entity.MemberStatus status) {
            super(status == com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED
                    ? com.example.timetoeat.domain.member.exception.MemberErrorCode.MEMBER_SUSPENDED
                    : com.example.timetoeat.domain.member.exception.MemberErrorCode.MEMBER_WITHDRAWN);
        }
    }

    @Transactional(noRollbackFor = {DemoRefreshClosedException.class, SessionTooOldException.class, InactiveMemberException.class,
            RefreshReuseDetectedException.class})
    public TokenDto reissue(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }

        jwtProvider.validate(refreshToken);

        String typ = jwtProvider.getPayload(refreshToken).get("typ", String.class);
        if (!"refresh".equals(typ)) {
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }

        Long memberId = jwtProvider.getId(refreshToken);
        Date now = Date.from(clock.instant());
        // 이 기기의 행을 잠근 뒤 회전한다. 같은 쿠키로 동시에 온 갱신은 여기서 줄을 선다.
        Optional<LockedSession> locked = lockSession(memberId, refreshToken, now);
        if (locked.isEmpty()) {
            revokeIfReplayed(memberId, refreshToken, now);
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }
        LockedSession session = locked.get();
        RefreshToken stored = session.row();

        // 행의 created_at = 그 기기에서 로그인한 시각(회전해도 바뀌지 않음)
        if (stored.getCreatedAt() != null && absoluteLifetimeDays > 0
                && stored.getCreatedAt().isBefore(LocalDateTime.now(clock).minusDays(absoluteLifetimeDays))) {
            refreshTokenRepository.delete(stored);
            throw new SessionTooOldException();
        }

        MemberEntity member = memberService.getById(memberId);
        if (!member.isActive()) {
            // 탈퇴·정지 회원은 새 토큰을 받지 못한다. 남은 기기 행도 모두 지운다.
            refreshTokenRepository.deleteAllByMemberId(memberId);
            throw new InactiveMemberException(member.getStatus());
        }
        if (com.example.timetoeat.global.auth.demo.DemoAccounts.isDemoEmail(member.getEmail())
                && (demoWindow == null || !demoWindow.isOpen())) {
            refreshTokenRepository.deleteAllByMemberId(memberId);
            throw new DemoRefreshClosedException();
        }
        // 세션 번호는 회원 엔티티 값을 그대로 쓴다. 회원 행을 잠그면 안 된다: 여기는 refresh 행을 먼저 잠그고,
        // 모든 기기 로그아웃은 회원 행 → refresh 행 순서로 잠가 순서가 엇갈려 교착된다. refresh 행 잠금만으로
        // 전체 로그아웃의 삭제를 기다리게 되어, 옛 번호로 나간 토큰은 그 행과 함께 지워진다.
        if (session.viaPreviousToken()) {
            // 유예 중인 이전 토큰: 회전하지 않고 이 기기의 지금 토큰을 다시 준다. 같은 쿠키로 여러 탭이 동시에
            // 갱신해도 모두 같은 토큰으로 모인다. 여기서 또 회전하면 먼저 나간 새 토큰이 바로 죽는다.
            return TokenDto.builder()
                    .accessToken(jwtProvider.generateAccessToken(member, now))
                    .refreshToken(stored.getToken())
                    .refreshTokenMaxAge((int) Math.max(0, stored.getExpiredAt().getTime() - now.getTime()))
                    .build();
        }
        TokenDto tokenDto = jwtProvider.issueToken(member, now);
        stored.rotate(tokenDto.getRefreshToken(), jwtProvider.getRefreshTokenExpiration(now),
                rotationGrace.previousValidUntil(now));
        return tokenDto;
    }

    /** 이 기기만 로그아웃한다. 같은 계정의 다른 기기 세션은 그대로 둔다. */
    @Transactional
    public void logout(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) return;

        jwtProvider.validate(refreshToken);

        String typ = jwtProvider.getPayload(refreshToken).get("typ", String.class);
        if (!"refresh".equals(typ)) {
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }

        Long memberId = jwtProvider.getId(refreshToken);
        lockSession(memberId, refreshToken, Date.from(clock.instant()))
                .ifPresent(s -> refreshTokenRepository.delete(s.row()));
    }

    /**
     * 같은 브라우저에서 다시 로그인할 때(로그아웃 없이 다른 계정·같은 계정) 이전 쿠키의 기기 행을 지운다.
     * 쿠키가 없거나 이미 무효면 아무것도 하지 않는다. 행이 쌓여 상한을 채우는 것을 막는다.
     */
    @Transactional
    public void retireQuietly(String previousRefreshToken) {
        if (!StringUtils.hasText(previousRefreshToken)) return;
        try {
            logout(previousRefreshToken);
        } catch (CustomException ignored) {
            // 만료·변조된 이전 쿠키: 지울 행이 없다
        }
    }

    /**
     * 유예가 지난 바로 앞 토큰이 다시 오면 그 기기 세션을 끝낸다(RFC 9700 4.14.2 재사용 탐지).
     * 회전된 토큰을 두 곳이 갖고 있다는 뜻이라 어느 쪽이 정상 사용자인지 모른다. 행을 지워 양쪽 모두 다시 로그인하게 한다.
     * 정상 사용자가 유예 뒤에 옛 쿠키로 오는 경우(응답 유실 뒤 오래 있다가 재시도)는 이미 그 세션을 쓸 수 없어 잃는 것이 없다.
     */
    private void revokeIfReplayed(Long memberId, String token, Date now) {
        Optional<RefreshToken> replayed = refreshTokenRepository.findReplayedForUpdate(token, now)
                .filter(rt -> memberId.equals(rt.getMemberId()));
        if (replayed.isEmpty()) return;
        log.warn("refresh 토큰 재사용 감지: 기기 세션을 끝냅니다. memberId={} sessionId={}", memberId, replayed.get().getId());
        refreshTokenRepository.delete(replayed.get());
        throw new RefreshReuseDetectedException();
    }

    /** 잠근 기기 행. viaPreviousToken 이면 쿠키의 토큰이 지금 토큰이 아니라 유예 중인 바로 앞 토큰이다. */
    private record LockedSession(RefreshToken row, boolean viaPreviousToken) {}

    /**
     * 쿠키의 토큰으로 이 기기의 행을 잠가 찾는다. 방금 회전돼 응답을 못 받은 이전 토큰(유예 안)이면 그 행을 찾는다.
     * 행의 회원이 토큰의 회원과 다르면 없는 것으로 본다.
     */
    private Optional<LockedSession> lockSession(Long memberId, String token, Date now) {
        Optional<RefreshToken> current = refreshTokenRepository.findByTokenForUpdate(token)
                .filter(rt -> memberId.equals(rt.getMemberId()));
        if (current.isPresent()) return current.map(rt -> new LockedSession(rt, false));
        return rotationGrace.lockSuccessor(memberId, token, now).map(rt -> new LockedSession(rt, true));
    }

    public String getTokenFromBearer(String bearerToken) {
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith(BEARER_PREFIX)) {
            String[] parts = bearerToken.split(" ");
            if (parts.length == 2) {
                return parts[1];
            }
        }
        return null;
    }
}
