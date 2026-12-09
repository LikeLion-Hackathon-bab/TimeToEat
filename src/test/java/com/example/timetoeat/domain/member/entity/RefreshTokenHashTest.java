package com.example.timetoeat.domain.member.entity;

import com.example.timetoeat.global.util.Sha256;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

/** refresh 토큰 행의 원문·해시 맞추기 규칙(#653). */
class RefreshTokenHashTest {
    private static final Date EXP = new Date(System.currentTimeMillis() + 60_000);
    private static final Date UNTIL = new Date(System.currentTimeMillis() + 30_000);

    @Test
    void hashMatchesMysqlSha2Format() {
        // SELECT SHA2('abc', 256)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc"));
    }

    @Test
    void stepOneKeepsRawAndHash() {
        RefreshToken row = RefreshToken.create(1L, "r0", EXP);
        assertEquals("r0", row.getToken());
        assertEquals(Sha256.hex("r0"), row.getTokenHash());
        row.rotate("r1", "c1", EXP, UNTIL, true);
        assertEquals("r1", row.getToken());
        assertEquals("r0", row.getPreviousToken());
        assertEquals(Sha256.hex("r0"), row.getPreviousTokenHash());
        assertEquals("c1", row.getTokenCipher());
        assertTrue(row.isCurrent("r1"));
        assertTrue(row.isPrevious("r0"));
    }

    @Test
    void hashOnlyDropsRawButStillMatches() {
        RefreshToken row = RefreshToken.create(1L, "r0", EXP, false);
        assertNull(row.getToken());
        assertTrue(row.isCurrent("r0"));
        assertFalse(row.isCurrent("r1"));
        row.rotate("r1", "c1", EXP, UNTIL, false);
        assertNull(row.getToken());
        assertNull(row.getPreviousToken());
        assertTrue(row.isCurrent("r1"));
        assertTrue(row.isPrevious("r0"));
        assertFalse(row.isPrevious("r1"));
    }

    @Test
    void rawWinsOverStaleHashLeftByOldServer() {
        RefreshToken row = RefreshToken.create(1L, "r0", EXP);
        // 이전 버전 서버의 회전: 원문만 바꾸고 해시는 r0 그대로
        ReflectionTestUtils.setField(row, "previousToken", "r0");
        ReflectionTestUtils.setField(row, "token", "r1");
        assertFalse(row.isCurrent("r0"), "해시가 옛 값이어도 원문 기준");
        assertTrue(row.isCurrent("r1"));
        assertTrue(row.isPrevious("r0"));
        // 다음 회전은 앞 토큰 해시를 원문에서 다시 구한다
        row.rotate("r2", "c2", EXP, UNTIL, false);
        assertEquals(Sha256.hex("r1"), row.getPreviousTokenHash());
        assertEquals(Sha256.hex("r2"), row.getTokenHash());
    }

    @Test
    void graceOffKeepsNoPrevious() {
        RefreshToken row = RefreshToken.create(1L, "r0", EXP);
        row.rotate("r1", "c1", EXP, null, true);
        assertNull(row.getPreviousToken());
        assertNull(row.getPreviousTokenHash());
        assertFalse(row.isPrevious("r0"));
    }
}
