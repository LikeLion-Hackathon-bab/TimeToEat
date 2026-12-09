package com.example.timetoeat.global.auth.jwt;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class RefreshTokenSealerTest {
    private final RefreshTokenSealer sealer = new RefreshTokenSealer("secret-a-0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8));

    @Test
    void sealsAndOpensWithTheSameKey() {
        String sealed = sealer.seal("eyJ.refresh.token");
        assertTrue(sealed.startsWith("v1."));
        assertFalse(sealed.contains("eyJ.refresh.token"));
        assertEquals("eyJ.refresh.token", sealer.open(sealed).orElseThrow());
        assertNotEquals(sealed, sealer.seal("eyJ.refresh.token"), "IV 가 매번 달라 같은 토큰도 다른 값");
    }

    @Test
    void otherKeyOrTamperedValueCannotBeOpened() {
        String sealed = sealer.seal("token");
        RefreshTokenSealer other = new RefreshTokenSealer("secret-b-0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8));
        assertTrue(other.open(sealed).isEmpty());
        char last = sealed.charAt(sealed.length() - 1);
        String tampered = sealed.substring(0, sealed.length() - 1) + (last == 'A' ? 'B' : 'A');
        assertTrue(sealer.open(tampered).isEmpty());
        assertTrue(sealer.open(null).isEmpty());
        assertTrue(sealer.open("v1.").isEmpty());
        assertTrue(sealer.open("v1.%%%").isEmpty());
        assertTrue(sealer.open("plain").isEmpty());
    }
}
