package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.GlobalErrorCode;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Component
@Slf4j
public class JwtProvider {
    public static final String BEARER_PREFIX = "Bearer ";

    @Value("${jwt.access-token-expiration}")
    private int accessTockenExpiration;

    @Value("${jwt.refresh-token-expiration}")
    private int refreshTockenExpiration;

    @PostConstruct
    public void init() {
        log.info("accessTokenExpiration = {}", accessTockenExpiration);
        log.info("refreshTokenExpiration = {}", refreshTockenExpiration);
    }

    private SecretKey secretKey;
    private JwtParser jwtParser;
    private final RefreshTokenSealer sealer;

    public JwtProvider(@Value("${jwt.secret}") String secret) {
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.sealer = new RefreshTokenSealer(secret.getBytes(StandardCharsets.UTF_8));
        this.jwtParser = Jwts.parser()
                .verifyWith(this.secretKey)
                .build();
    }

    /** access 토큰의 세션 번호 클레임 이름. 이 클레임이 없는 옛 토큰은 0 으로 본다. */
    public static final String SESSION_VERSION_CLAIM = "sv";

    public TokenDto issueToken(MemberEntity memberEntity, Date now) {
        return issueToken(memberEntity, now, memberEntity.getSessionVersion());
    }

    /** 세션 번호를 따로 받아 발급한다. 로그인은 잠금 읽기로 얻은 번호를 넘긴다. */
    public TokenDto issueToken(MemberEntity memberEntity, Date now, int sessionVersion) {
        String accessToken = generateAccessToken(memberEntity, now, sessionVersion);
        String refreshToken = generateRefreshToken(memberEntity, now);

        return TokenDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .refreshTokenMaxAge(refreshTockenExpiration)
                .build();
    }

    public Date getRefreshTokenExpiration(Date now) {
        return new Date(now.getTime() + refreshTockenExpiration);
    }

    public String generateAccessToken(MemberEntity memberEntity, Date now) {
        return generateAccessToken(memberEntity, now, memberEntity.getSessionVersion());
    }

    String generateAccessToken(MemberEntity memberEntity, Date now, int sessionVersion) {
        String roleKey = memberEntity.getRole().getKey();
        return Jwts.builder()
                .subject(String.valueOf(memberEntity.getId()))
                .issuedAt(now)
                .expiration(new Date(now.getTime() + accessTockenExpiration))
                .claim("username", memberEntity.getUsername())
                // email 은 넣지 않는다. 페이로드는 서명만 되고 암호화되지 않아 토큰을 가진 쪽(브라우저 저장소·Socket·로그) 누구나
                // 읽었고, 쓰는 곳도 없었다(SA-4). 회원 이메일이 필요하면 DB 에서 읽는다.
                .claim("role", roleKey)
                // 세션 번호. 모든 기기 로그아웃 뒤에는 회원의 번호가 올라가 이 토큰이 막힌다.
                .claim(SESSION_VERSION_CLAIM, sessionVersion)
                .signWith(secretKey)
                .compact();
    }

    String generateRefreshToken(MemberEntity memberEntity, Date now) {
        return Jwts.builder()
                .subject(String.valueOf(memberEntity.getId()))
                .issuedAt(now)
                .expiration(getRefreshTokenExpiration(now))
                .claim("typ", "refresh")
                // 같은 초에 같은 회원이 두 기기에서 로그인해도 토큰이 겹치지 않게 한다(token 열은 unique).
                .id(java.util.UUID.randomUUID().toString())
                .signWith(secretKey)
                .compact();
    }

    /** 정지 회원 이의 제기 토큰의 typ. access 검증(validateAccess)은 typ 가 있는 토큰을 모두 막는다. */
    public static final String APPEAL_TYP = "suspension-appeal";
    /** 이의 제기 토큰 유효 시간. 로그인 한 번으로 이유를 적고 보낼 만큼만 준다. */
    public static final long APPEAL_TOKEN_MILLIS = 30L * 60 * 1000;

    /**
     * 정지된 회원이 이의 제기 화면에서만 쓰는 짧은 토큰. 다른 API 는 이 토큰으로 열리지 않는다(typ 가 있어 access 검증에서 401).
     * refresh 쿠키로 본인임이 확인된 뒤(JwtService.reissue)에만 나간다.
     */
    public String generateAppealToken(Long memberId, Date now) {
        return Jwts.builder()
                .subject(String.valueOf(memberId))
                .issuedAt(now)
                .expiration(new Date(now.getTime() + APPEAL_TOKEN_MILLIS))
                .claim("typ", APPEAL_TYP)
                .signWith(secretKey)
                .compact();
    }

    /** 이의 제기 토큰을 검증하고 회원 번호를 돌려준다. 만료는 EXPIRED_TOKEN, 다른 종류·형식 오류는 INVALID_TOKEN(401). */
    public Long validateAppeal(String token) {
        Claims claims = verifiedClaims(token);
        try {
            if (!APPEAL_TYP.equals(claims.get("typ", String.class)) || claims.getExpiration() == null) {
                throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
            }
            return Long.valueOf(claims.getSubject());
        } catch (CustomException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        }
    }

    /** refresh 토큰을 서버 키로 암호화한다. DB 의 token_cipher 열에 둔다(#653). */
    public String sealRefreshToken(String token) {
        return sealer.seal(token);
    }

    /** sealRefreshToken 으로 만든 값을 푼다. 풀 수 없으면 빈 값. */
    public java.util.Optional<String> openRefreshToken(String sealed) {
        return sealer.open(sealed);
    }

    public void validate(String token) {
        verifiedClaims(token);
    }

    /**
     * 쿠키로 온 refresh 토큰을 한 번만 풀어 검증하고 회원 번호를 돌려준다.
     * 서명·만료는 {@link #validate} 와 같은 오류로, typ 가 refresh 가 아니거나 회원 번호(sub)가 없거나 숫자가 아니면 INVALID_REFRESH_TOKEN(401).
     * 예전에는 검증·typ·회원 번호를 따로 읽어 같은 토큰을 세 번 풀었고, sub 가 이상하면 500 이 났다.
     */
    public Long validateRefresh(String token) {
        Claims claims = verifiedClaims(token);
        try {
            if (!"refresh".equals(claims.get("typ", String.class))) {
                throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
            }
            return Long.valueOf(claims.getSubject());
        } catch (CustomException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CustomException(GlobalErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

    private Claims verifiedClaims(String token) {
        try {
            return this.getPayload(token);
        } catch (SecurityException e) {
            throw new CustomException(GlobalErrorCode.UNAUTHORIZED);
        } catch (MalformedJwtException e) {
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        } catch (ExpiredJwtException e) {
            throw new CustomException(GlobalErrorCode.EXPIRED_TOKEN);
        } catch (UnsupportedJwtException e) {
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        } catch (JwtException | IllegalArgumentException e) {
            // 서명 불일치(io.jsonwebtoken.security.SignatureException 등)·빈 값. 위 SecurityException 은
            // java.lang 쪽이라 jjwt 서명 예외를 잡지 못해 500 이 났다.
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        }
    }

    /**
     * Authorization 헤더로 온 access 토큰을 검증하고 내용을 돌려준다.
     * 서명·만료 검사(validate)에 더해 아래 토큰도 INVALID_TOKEN(401)으로 막는다. 그냥 두면 NPE 등으로 500 이 난다.
     * - typ 가 있는 토큰(refresh 등). 지금 access 토큰에는 typ 가 없다.
     * - 만료 시각(exp)이 없는 토큰
     * - 회원 번호(sub)·역할(role)이 없거나 잘못된 토큰, 문자열 클레임 타입이 틀린 토큰
     */
    public Claims validateAccess(String token) {
        Claims claims;
        try {
            claims = this.getPayload(token);
        } catch (ExpiredJwtException e) {
            throw new CustomException(GlobalErrorCode.EXPIRED_TOKEN);
        } catch (JwtException | IllegalArgumentException e) {
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        }
        try {
            if (claims.get("typ") != null || claims.getExpiration() == null) {
                throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
            }
            Long.valueOf(claims.getSubject());
            Role.valueOf(claims.get("role", String.class));
            claims.get("username", String.class);
            // 예전에 나간 토큰(만료 전)에는 email 이 있다. 있으면 문자열이어야 한다. 새 토큰에는 없다(null).
            claims.get("email", String.class);
        } catch (CustomException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CustomException(GlobalErrorCode.INVALID_TOKEN);
        }
        return claims;
    }

    public Claims getPayload(String token) {
        return jwtParser
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long getId(String token) {
        return Long.valueOf(getPayload(token).getSubject());
    }

    public String getUsername(String token) {
        return getPayload(token).get("username", String.class);
    }

    public String getRole(String token) {
        return getPayload(token).get("role", String.class);
    }

}
