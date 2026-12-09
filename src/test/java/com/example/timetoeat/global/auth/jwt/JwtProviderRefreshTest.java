package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.error.GlobalErrorCode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** refresh 토큰 검증을 한 번 풀기로 줄인 것(validateRefresh). 오류 코드는 예전과 같다. */
class JwtProviderRefreshTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private JwtProvider provider;
    private final MemberEntity member = MemberEntity.builder().id(7L).username("g").email("g@test").role(Role.ROLE_MEMBER).build();

    @BeforeEach
    void setUp() {
        provider = spy(new JwtProvider(SECRET));
        ReflectionTestUtils.setField(provider, "accessTockenExpiration", 3_600_000);
        ReflectionTestUtils.setField(provider, "refreshTockenExpiration", 604_800_000);
    }

    private CustomException fails(String token) {
        return assertThrows(CustomException.class, () -> provider.validateRefresh(token));
    }

    @Test
    void refreshTokenIsParsedOnceAndGivesTheMemberId() {
        String token = provider.generateRefreshToken(member, new Date());
        assertEquals(7L, provider.validateRefresh(token));
        verify(provider, times(1)).getPayload(token);
    }

    @Test
    void accessTokenIsNotARefreshToken() {
        assertEquals(GlobalErrorCode.INVALID_REFRESH_TOKEN, fails(provider.generateAccessToken(member, new Date())).getBaseError());
    }

    @Test
    void sameErrorsAsBeforeForBrokenOrExpiredTokens() {
        assertEquals(GlobalErrorCode.EXPIRED_TOKEN,
                fails(provider.generateRefreshToken(member, new Date(System.currentTimeMillis() - 700_000_000L))).getBaseError());
        assertEquals(GlobalErrorCode.INVALID_TOKEN, fails("not-a-jwt").getBaseError());
        String otherKey = Jwts.builder().subject("7").claim("typ", "refresh")
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor("ffffffffffffffffffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8))).compact();
        assertEquals(GlobalErrorCode.INVALID_TOKEN, fails(otherKey).getBaseError());
    }

    @Test
    void refreshTokenWithoutUsableMemberIdIs401Not500() {
        var key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Date exp = new Date(System.currentTimeMillis() + 60_000);
        String noSub = Jwts.builder().claim("typ", "refresh").expiration(exp).signWith(key).compact();
        String textSub = Jwts.builder().subject("abc").claim("typ", "refresh").expiration(exp).signWith(key).compact();
        String numberTyp = Jwts.builder().subject("7").claim("typ", 1).expiration(exp).signWith(key).compact();
        assertEquals(GlobalErrorCode.INVALID_REFRESH_TOKEN, fails(noSub).getBaseError());
        assertEquals(GlobalErrorCode.INVALID_REFRESH_TOKEN, fails(textSub).getBaseError());
        assertEquals(GlobalErrorCode.INVALID_REFRESH_TOKEN, fails(numberTyp).getBaseError());
    }
}
