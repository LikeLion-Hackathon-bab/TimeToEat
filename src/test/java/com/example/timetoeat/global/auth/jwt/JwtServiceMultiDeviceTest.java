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

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 같은 계정으로 여러 기기에서 로그인한 경우(휴대폰과 PC, 시연 계정을 여러 사람이 함께 씀). */
class JwtServiceMultiDeviceTest {
    private JwtProvider provider;
    private RefreshTokenRepository repo;
    private final Map<Long, RefreshToken> rows = new LinkedHashMap<>();
    private final AtomicLong seq = new AtomicLong();
    private JwtService svc;

    @BeforeEach
    void setUp() {
        provider = new JwtProvider("0123456789abcdef0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(provider, "accessTockenExpiration", 3_600_000);
        ReflectionTestUtils.setField(provider, "refreshTockenExpiration", 604_800_000);
        MemberService members = mock(MemberService.class);
        when(members.getById(anyLong())).thenAnswer(i -> MemberEntity.builder().id(i.getArgument(0))
                .username("m").email("m" + i.getArgument(0) + "@test").role(Role.ROLE_MEMBER).build());
        repo = mock(RefreshTokenRepository.class);
        when(repo.save(any())).thenAnswer(i -> {
            RefreshToken rt = i.getArgument(0);
            long id = seq.incrementAndGet();
            ReflectionTestUtils.setField(rt, "id", id);
            ReflectionTestUtils.setField(rt, "updatedAt", LocalDateTime.now().plusNanos(id));
            rows.put(id, rt);
            return rt;
        });
        when(repo.findByTokenForUpdate(anyString())).thenAnswer(i -> rows.values().stream()
                .filter(r -> r.getToken().equals(i.getArgument(0))).findFirst());
        when(repo.findByPreviousTokenForUpdate(anyString(), any()))
                .thenAnswer(i -> RefreshRowFakes.byPreviousToken(rows.values(), i.getArgument(0), i.getArgument(1)));
        when(repo.findAllByMemberIdOrderByUpdatedAtDescIdDesc(anyLong())).thenAnswer(i -> rows.values().stream()
                .filter(r -> r.getMemberId().equals(i.getArgument(0)))
                .sorted(Comparator.comparing(RefreshToken::getId).reversed()).toList());
        doAnswer(i -> { rows.remove(((RefreshToken) i.getArgument(0)).getId()); return null; }).when(repo).delete(any());
        doAnswer(i -> { ((List<RefreshToken>) i.getArgument(0)).forEach(r -> rows.remove(r.getId())); return null; })
                .when(repo).deleteAllInBatch(anyList());
        svc = new JwtService(provider, repo, members, new RefreshRotationGrace(repo, 30_000),
                java.time.Clock.systemDefaultZone());
    }

    @Test
    void secondDeviceLoginKeepsFirstDeviceSession() {
        String phone = svc.issueForMember(3L).getRefreshToken();
        String laptop = svc.issueForMember(3L).getRefreshToken();
        assertNotEquals(phone, laptop);
        // 앞 기기도 갱신된다(예전에는 INVALID_REFRESH_TOKEN 으로 로그아웃됐다)
        assertNotNull(svc.reissue(phone).getAccessToken());
        assertNotNull(svc.reissue(laptop).getAccessToken());
        assertEquals(2, rows.size());
    }

    @Test
    void sameSecondLoginsGetDifferentTokens() {
        Date now = new Date();
        MemberEntity m = MemberEntity.builder().id(3L).username("m").email("m@test").role(Role.ROLE_MEMBER).build();
        assertNotEquals(provider.generateRefreshToken(m, now), provider.generateRefreshToken(m, now));
    }

    @Test
    void logoutEndsOnlyThisDevice() {
        String phone = svc.issueForMember(3L).getRefreshToken();
        String laptop = svc.issueForMember(3L).getRefreshToken();
        svc.logout(phone);
        assertThrows(CustomException.class, () -> svc.reissue(phone));
        assertNotNull(svc.reissue(laptop).getAccessToken());
    }

    @Test
    void graceRetryReturnsTheSameDeviceRowToken() {
        String phone = svc.issueForMember(3L).getRefreshToken();
        String laptop = svc.issueForMember(3L).getRefreshToken();
        svc.reissue(phone);                       // 응답 유실
        String retried = svc.reissue(phone).getRefreshToken(); // 이전 토큰으로 재시도
        assertEquals(2, rows.size());
        assertTrue(rows.values().stream().anyMatch(r -> r.getToken().equals(retried)));
        assertTrue(rows.values().stream().anyMatch(r -> r.getToken().equals(laptop)), "다른 기기 행은 그대로");
    }

    @Test
    void logoutWithPreviousTokenInGraceEndsThatDevice() {
        String phone = svc.issueForMember(3L).getRefreshToken();
        String rotated = svc.reissue(phone).getRefreshToken(); // 쿠키에는 phone 이 남음
        svc.logout(phone);
        assertThrows(CustomException.class, () -> svc.reissue(rotated));
        assertTrue(rows.isEmpty());
    }

    @Test
    void rowOfAnotherMemberIsNotUsed() {
        svc.issueForMember(3L);
        MemberEntity four = MemberEntity.builder().id(4L).username("d").email("d@test").role(Role.ROLE_MEMBER).build();
        String forMember4 = provider.generateRefreshToken(four, new Date());
        RefreshToken row3 = rows.values().iterator().next();
        ReflectionTestUtils.setField(row3, "token", forMember4); // 행의 회원과 토큰의 회원이 다른 상황
        assertThrows(CustomException.class, () -> svc.reissue(forMember4));
    }

    @Test
    void oldestDeviceDroppedOverCap() {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < JwtService.MAX_SESSIONS_PER_MEMBER + 2; i++) tokens.add(svc.issueForMember(3L).getRefreshToken());
        assertEquals(JwtService.MAX_SESSIONS_PER_MEMBER, rows.size());
        assertThrows(CustomException.class, () -> svc.reissue(tokens.get(0)));
        assertNotNull(svc.reissue(tokens.get(tokens.size() - 1)).getAccessToken());
    }

    @Test
    void retireQuietlyIgnoresGarbage() {
        assertDoesNotThrow(() -> svc.retireQuietly("not-a-jwt"));
        assertDoesNotThrow(() -> svc.retireQuietly(null));
        String phone = svc.issueForMember(3L).getRefreshToken();
        svc.retireQuietly(phone);
        assertTrue(rows.isEmpty());
    }
}
