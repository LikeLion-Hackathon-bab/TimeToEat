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
    /**
     * refresh 토큰 원문도 DB 에 남길지(#653). 1단계는 true 였다: 이전 버전 서버가 겹치기 배포 중 원문으로 행을 찾았다.
     * 2단계부터 false: 해시와 암호문만 남긴다. 1단계 서버도 해시로 찾으므로 겹치기 배포 중에도 된다.
     * 읽을 때는 이 값과 상관없이 원문·해시 둘 다 본다(원문이 남은 행은 2단계 SQL 이 비운다).
     */
    @org.springframework.beans.factory.annotation.Value("${jwt.refresh-keep-raw-token:false}")
    private boolean keepRawToken = false;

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
        refreshTokenRepository.save(RefreshToken.create(memberId, tokenDto.getRefreshToken(), refreshExp, keepRawToken));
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

    /**
     * 정지 회원의 refresh. 새 토큰 대신 이의 제기 화면에서만 쓰는 짧은 토큰을 응답에 담는다(403 MEMBER_SUSPENDED, data.appealToken).
     * refresh 쿠키로 본인임을 확인한 뒤에만 나가므로, 정지 회원이 쓸 수 있는 곳은 이의 제기 API 뿐이다.
     */
    public static class SuspendedMemberException extends InactiveMemberException {
        private final String appealToken;

        SuspendedMemberException(String appealToken) {
            super(com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED);
            this.appealToken = appealToken;
        }

        public String getAppealToken() { return appealToken; }
    }

    @Transactional(noRollbackFor = {DemoRefreshClosedException.class, SessionTooOldException.class, InactiveMemberException.class,
            RefreshReuseDetectedException.class})
    public TokenDto reissue(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }

        Long memberId = jwtProvider.validateRefresh(refreshToken);
        Date now = Date.from(clock.instant());
        // 이 기기의 행을 잠근 뒤 회전한다. 같은 쿠키로 동시에 온 갱신은 여기서 줄을 선다.
        LockedSession session = lockSession(memberId, refreshToken, now)
                .orElseThrow(() -> new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN));
        RefreshToken stored = session.row();
        if (session.match() == SessionMatch.REPLAYED) {
            revokeReplayed(memberId, stored);
        }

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
            if (member.getStatus() == com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED) {
                throw new SuspendedMemberException(jwtProvider.generateAppealToken(memberId, now));
            }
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
        if (session.match() == SessionMatch.PREVIOUS_IN_GRACE) {
            // 유예 중인 이전 토큰: 회전하지 않고 이 기기의 지금 토큰을 다시 준다. 같은 쿠키로 여러 탭이 동시에
            // 갱신해도 모두 같은 토큰으로 모인다. 여기서 또 회전하면 먼저 나간 새 토큰이 바로 죽는다.
            Optional<String> current = currentTokenOf(stored);
            if (current.isPresent()) {
                return TokenDto.builder()
                        .accessToken(jwtProvider.generateAccessToken(member, now))
                        .refreshToken(current.get())
                        .refreshTokenMaxAge((int) Math.max(0, stored.getExpiredAt().getTime() - now.getTime()))
                        .build();
            }
            // 지금 토큰을 되찾을 수 없는 행(원문도 암호문도 없음): 401 대신 새로 회전한다.
        }
        TokenDto tokenDto = jwtProvider.issueToken(member, now);
        stored.rotate(tokenDto.getRefreshToken(), jwtProvider.sealRefreshToken(tokenDto.getRefreshToken()),
                jwtProvider.getRefreshTokenExpiration(now), rotationGrace.previousValidUntil(now), keepRawToken);
        return tokenDto;
    }

    /** 이 기기만 로그아웃한다. 같은 계정의 다른 기기 세션은 그대로 둔다. */
    @Transactional
    public void logout(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) return;

        Long memberId = jwtProvider.validateRefresh(refreshToken);
        lockSession(memberId, refreshToken, Date.from(clock.instant()))
                .filter(s -> s.match() != SessionMatch.REPLAYED)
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
    private void revokeReplayed(Long memberId, RefreshToken replayed) {
        log.warn("refresh 토큰 재사용 감지: 기기 세션을 끝냅니다. memberId={} sessionId={}", memberId, replayed.getId());
        refreshTokenRepository.delete(replayed);
        throw new RefreshReuseDetectedException();
    }

    /** 행의 지금 토큰 원문. 원문 열이 비었으면(해시 저장) 암호문을 푼다. */
    private Optional<String> currentTokenOf(RefreshToken row) {
        if (row.getToken() != null) return Optional.of(row.getToken());
        return Optional.ofNullable(row.getTokenCipher())
                .flatMap(jwtProvider::openRefreshToken)
                .filter(row::isCurrent);
    }

    /** 쿠키 토큰이 잠근 행의 무엇과 맞았는지. */
    private enum SessionMatch {
        /** 지금 토큰 */
        CURRENT,
        /** 유예 중인 바로 앞 토큰 */
        PREVIOUS_IN_GRACE,
        /** 유예가 지난 바로 앞 토큰(재사용) */
        REPLAYED
    }

    /** 잠근 기기 행과 쿠키 토큰이 그 행의 무엇과 맞았는지. */
    private record LockedSession(RefreshToken row, SessionMatch match) {}

    /**
     * 쿠키의 토큰으로 이 기기의 행을 잠가 찾는다(#630).
     * 1) 잠그지 않고 행 id 를 찾는다(지금 토큰, 없으면 바로 앞 토큰). 2) 그 행을 PK 로만 잠근다.
     * 3) 잠근 뒤 최신 값으로 다시 맞춰 본다. 기다리는 동안 다른 요청이 회전했으면 결과가 바뀐다
     *    (지금 토큰이었다가 유예 중인 앞 토큰이 되거나, 앞 토큰이었다가 두 번 전 토큰이 되어 없음).
     * 색인 잠금을 잡지 않으므로, 행을 잡고 회전하는 요청과 서로 기다리는 일이 없다.
     * 행의 회원이 토큰의 회원과 다르면 없는 것으로 본다.
     */
    private Optional<LockedSession> lockSession(Long memberId, String token, Date now) {
        Optional<Long> id = refreshTokenRepository.findIdByToken(token);
        if (id.isEmpty()) id = refreshTokenRepository.findIdsByPreviousToken(token).stream().findFirst();
        return id.flatMap(refreshTokenRepository::findByIdForUpdate)
                .filter(rt -> memberId.equals(rt.getMemberId()))
                .flatMap(rt -> {
                    if (rt.isCurrent(token)) return Optional.of(new LockedSession(rt, SessionMatch.CURRENT));
                    return switch (rotationGrace.matchPrevious(rt, token, now)) {
                        case IN_GRACE -> Optional.of(new LockedSession(rt, SessionMatch.PREVIOUS_IN_GRACE));
                        case REPLAYED -> Optional.of(new LockedSession(rt, SessionMatch.REPLAYED));
                        case NONE -> Optional.empty();
                    };
                });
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
