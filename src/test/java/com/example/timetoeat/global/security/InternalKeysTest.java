package com.example.timetoeat.global.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** RX-6: 서버 간 키를 방향별로 나누고, 새 값이 없으면 ROOM_RESULT_KEY 로 대신 쓴다. */
class InternalKeysTest {

    @Test
    void outgoingPrefersDirectionalKeyAndFallsBackToLegacy() {
        assertEquals("new", InternalKeys.outgoing("new", "old"));
        assertEquals("old", InternalKeys.outgoing(null, "old"));
        assertEquals("old", InternalKeys.outgoing("", "old"), ".env 에 빈 값으로 적혀 있어도 예전 키를 쓴다");
        assertEquals("old", InternalKeys.outgoing("  ", "old"));
        assertEquals("", InternalKeys.outgoing(null, null));
    }

    @Test
    void incomingAcceptsDirectionalKeyAndLegacyWhileItIsStillSet() {
        assertTrue(InternalKeys.matches("new", "new", "old"));
        assertTrue(InternalKeys.matches("old", "new", "old"), "옮기는 동안은 예전 키도 받는다");
        assertTrue(InternalKeys.matches("old", "", "old"), "새 값이 없으면 예전 키만");
        assertFalse(InternalKeys.matches("old", "new", ""), "예전 키를 지우면 방향별 키만 받는다");
        assertFalse(InternalKeys.matches("other", "new", "old"));
    }

    @Test
    void emptyOrMissingNeverMatches() {
        assertFalse(InternalKeys.matches("", "", ""));
        assertFalse(InternalKeys.matches(null, "new", "old"));
        assertFalse(InternalKeys.matches("", "new", "old"));
        assertFalse(InternalKeys.matches("x", null, null), "키가 하나도 없으면 모두 거절");
        assertFalse(InternalKeys.configured(" ", null));
        assertTrue(InternalKeys.configured(null, "old"));
    }

    @Test
    void comparisonIsByWholeValue() {
        assertFalse(InternalKeys.matches("new", "new-longer", null), "앞부분만 같으면 안 된다");
        assertFalse(InternalKeys.matches("new-longer", "new", null));
        assertTrue(InternalKeys.matches("키-한글", "키-한글", null));
    }
}
