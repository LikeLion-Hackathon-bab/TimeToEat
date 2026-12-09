package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.service.MemberService;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 갱신 응답이 브라우저에 닿지 못해 쿠키에 이전 refresh 토큰이 남은 경우(새로고침과 갱신이 겹침). */
class JwtServiceReissueTest {
    private JwtProvider provider;
    private RefreshTokenRepository repo;
    private MemberService members;
    private RefreshToken row;
    private RefreshRowFakes.MutableClock clock;

    @BeforeEach
    void setUp() {
        provider = new JwtProvider("0123456789abcdef0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(provider, "accessTockenExpiration", 3_600_000);
        ReflectionTestUtils.setField(provider, "refreshTockenExpiration", 604_800_000);
        repo = mock(RefreshTokenRepository.class);
        members = mock(MemberService.class);
        MemberEntity member = MemberEntity.builder().id(2L).username("b").email("b@test").role(Role.ROLE_MEMBER).build();
        when(members.getById(2L)).thenReturn(member);
        row = RefreshToken.create(2L, provider.generateRefreshToken(member, new Date(System.currentTimeMillis() - 5_000)),
                new Date(System.currentTimeMillis() + 604_800_000));
        ReflectionTestUtils.setField(row, "id", 11L);
        // 실제 DB처럼 현재 토큰으로만 행을 찾는다
        RefreshRowFakes.stubLookups(repo, () -> List.of(row));
        clock = new RefreshRowFakes.MutableClock(Instant.now());
    }

    private JwtService service(long graceMs) {
        return new JwtService(provider, repo, members, new RefreshRotationGrace(repo, graceMs), clock);
    }

    @Test
    void previousTokenWithinGraceGetsTheCurrentToken() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken(); // 응답 유실: 브라우저는 r1을 받지 못함
        assertNotEquals(r0, r1);
        var retried = svc.reissue(r0); // 새로고침 후 쿠키의 r0로 재시도
        assertEquals(r1, retried.getRefreshToken(), "다시 회전하지 않고 지금 토큰을 준다");
        assertEquals(r1, row.getToken());
        assertNotNull(retried.getAccessToken());
        assertTrue(retried.getRefreshTokenMaxAge() > 604_000_000, "쿠키 수명은 행의 남은 기간");
    }

    @Test
    void manyTabsWithTheSameOldCookieAllGetTheSameToken() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        // 예전 메모리 방식은 재시도마다 다시 회전해서, 먼저 나간 r1 이 바로 죽을 수 있었다
        assertEquals(r1, svc.reissue(r0).getRefreshToken());
        assertEquals(r1, svc.reissue(r0).getRefreshToken());
        assertNotEquals(r1, svc.reissue(r1).getRefreshToken(), "지금 토큰으로 오면 평소처럼 회전");
    }

    /** 다른 요청이 같은 행을 r1 → r2 로 회전하고 커밋한 직후에 잠금을 얻은 것처럼 만든다. */
    private String rotateByOtherTabWhileWaiting() {
        String r2 = provider.generateRefreshToken(members.getById(2L), new Date(clock.millis() + 1_000));
        when(repo.findByIdForUpdate(11L)).thenAnswer(i -> {
            if (!row.getToken().equals(r2)) {
                row.rotate(r2, new Date(clock.millis() + 604_800_000), new Date(clock.millis() + 30_000));
            }
            return Optional.of(row);
        });
        return r2;
    }

    @Test
    void currentTokenRotatedWhileWaitingForTheLockGetsTheNewToken() {
        JwtService svc = service(30_000);
        String r1 = svc.reissue(row.getToken()).getRefreshToken();
        String r2 = rotateByOtherTabWhileWaiting();
        // id 는 r1 로 찾았지만 잠근 행에서는 r1 이 유예 중인 앞 토큰이다: 다시 회전하지 않고 r2 를 준다
        assertEquals(r2, svc.reissue(r1).getRefreshToken());
        assertEquals(r2, row.getToken());
    }

    @Test
    void previousTokenTwoStepsBackAfterWaitingIsRejectedWithoutEndingTheSession() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        svc.reissue(r0);
        rotateByOtherTabWhileWaiting();
        // id 는 r0(바로 앞 토큰)으로 찾았지만, 잠근 뒤에는 두 번 전 토큰이다: 401 만 하고 행은 그대로
        CustomException e = assertThrows(CustomException.class, () -> svc.reissue(r0));
        assertFalse(e instanceof JwtService.RefreshReuseDetectedException);
        verify(repo, never()).delete(any());
    }

    @Test
    void locksTheRowOnlyByPrimaryKey() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        svc.reissue(r0);
        svc.reissue(r1);
        verify(repo, times(3)).findByIdForUpdate(11L);
    }

    @Test
    void previousTokenIsRejectedAfterGrace() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        svc.reissue(r0);
        clock.advance(Duration.ofSeconds(31));
        assertThrows(CustomException.class, () -> svc.reissue(r0));
    }

    @Test
    void replayedTokenAfterGraceEndsThatDeviceSession() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        svc.reissue(r0); // 정상 사용자(또는 공격자)가 먼저 회전
        clock.advance(Duration.ofSeconds(31));
        assertThrows(JwtService.RefreshReuseDetectedException.class, () -> svc.reissue(r0)); // 복사된 옛 토큰
        verify(repo).delete(row);
    }

    @Test
    void unknownOrTwoStepsOldTokenDoesNotEndTheSession() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        svc.reissue(r1);
        clock.advance(Duration.ofSeconds(31));
        CustomException e = assertThrows(CustomException.class, () -> svc.reissue(r0));
        assertFalse(e instanceof JwtService.RefreshReuseDetectedException);
        verify(repo, never()).delete(any());
    }

    @Test
    void tokenTwoRotationsBackIsRejected() {
        JwtService svc = service(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        svc.reissue(r1);
        assertThrows(CustomException.class, () -> svc.reissue(r0));
    }

    @Test
    void graceSurvivesANewServiceInstance() {
        String r0 = row.getToken();
        String r1 = service(30_000).reissue(r0).getRefreshToken();
        // 서버 재시작: 새 인스턴스에는 메모리 상태가 없다. 유예는 행에 있다
        assertEquals(r1, service(30_000).reissue(r0).getRefreshToken());
    }

    @Test
    void previousTokenIsRejectedWithoutGrace() {
        JwtService svc = service(0);
        String r0 = row.getToken();
        svc.reissue(r0);
        assertThrows(CustomException.class, () -> svc.reissue(r0));
    }

    @Test
    void unknownTokenIsRejected() {
        JwtService svc = service(30_000);
        MemberEntity other = MemberEntity.builder().id(2L).username("b").email("b@test").role(Role.ROLE_MEMBER).build();
        String forged = provider.generateRefreshToken(other, new Date(System.currentTimeMillis() - 60_000));
        assertThrows(CustomException.class, () -> svc.reissue(forged));
    }

    @Test
    void inactiveMemberCannotReissueAndAllSessionsAreRemoved() {
        MemberEntity withdrawn = MemberEntity.builder().id(2L).username("b").email("b@test").role(Role.ROLE_MEMBER).build();
        withdrawn.changeStatus(com.example.timetoeat.domain.member.entity.MemberStatus.WITHDRAWN, java.time.LocalDateTime.now());
        when(members.getById(2L)).thenReturn(withdrawn);
        CustomException e = assertThrows(CustomException.class, () -> service(30_000).reissue(row.getToken()));
        assertEquals(com.example.timetoeat.domain.member.exception.MemberErrorCode.MEMBER_WITHDRAWN, e.getBaseError());
        verify(repo).deleteAllByMemberId(2L);
    }

    @Test
    void suspendedMemberGets403OnReissue() {
        MemberEntity suspended = MemberEntity.builder().id(2L).username("b").email("b@test").role(Role.ROLE_MEMBER).build();
        suspended.changeStatus(com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED, java.time.LocalDateTime.now());
        when(members.getById(2L)).thenReturn(suspended);
        CustomException e = assertThrows(CustomException.class, () -> service(30_000).reissue(row.getToken()));
        assertEquals(com.example.timetoeat.domain.member.exception.MemberErrorCode.MEMBER_SUSPENDED, e.getBaseError());
    }
    /** 2단계 서버: 원문 없이 해시와 암호문만 남긴다(#653). */
    private JwtService hashOnlyService(long graceMs) {
        JwtService svc = service(graceMs);
        ReflectionTestUtils.setField(svc, "keepRawToken", false);
        return svc;
    }

    @Test
    void hashOnlyRowsStillHonourGraceWithTheSameCurrentToken() {
        JwtService svc = hashOnlyService(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        assertNull(row.getToken(), "원문은 남기지 않는다");
        assertNull(row.getPreviousToken());
        assertEquals(com.example.timetoeat.global.util.Sha256.hex(r1), row.getTokenHash());
        assertEquals(com.example.timetoeat.global.util.Sha256.hex(r0), row.getPreviousTokenHash());
        // 여러 탭이 같은 옛 쿠키로 와도 모두 r1 로 모인다(암호문을 풀어 다시 준다)
        assertEquals(r1, svc.reissue(r0).getRefreshToken());
        assertEquals(r1, svc.reissue(r0).getRefreshToken());
        String r2 = svc.reissue(r1).getRefreshToken();
        assertNotEquals(r1, r2);
        assertThrows(CustomException.class, () -> svc.reissue(r0));
    }

    @Test
    void hashOnlyReplayAfterGraceEndsThatDeviceSession() {
        JwtService svc = hashOnlyService(30_000);
        String r0 = row.getToken();
        svc.reissue(r0);
        clock.advance(Duration.ofSeconds(31));
        assertThrows(JwtService.RefreshReuseDetectedException.class, () -> svc.reissue(r0));
        verify(repo).delete(row);
    }

    @Test
    void graceRowWithoutRawOrReadableCipherRotatesInsteadOfFailing() {
        JwtService svc = hashOnlyService(30_000);
        String r0 = row.getToken();
        String r1 = svc.reissue(r0).getRefreshToken();
        ReflectionTestUtils.setField(row, "tokenCipher", "v1.broken");
        String again = svc.reissue(r0).getRefreshToken();
        assertNotEquals(r1, again, "지금 토큰을 되찾을 수 없으면 새로 회전한다");
        assertTrue(row.isCurrent(again));
    }
}
