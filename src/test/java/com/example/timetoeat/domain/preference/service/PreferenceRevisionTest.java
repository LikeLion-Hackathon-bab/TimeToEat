package com.example.timetoeat.domain.preference.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 취향 revision 은 행 순서와 무관하고, 선호·비선호·알레르기·직접 입력 알레르기 중 하나만 바뀌어도 달라진다. */
class PreferenceRevisionTest {
    @Test
    void orderDoesNotMatterButContentDoes() {
        String a = PreferenceRevision.hash(List.of("LIKE:01", "DISLIKE:02", "CUSTOM:새우"));
        assertEquals(a, PreferenceRevision.hash(List.of("CUSTOM:새우", "LIKE:01", "DISLIKE:02")));
        assertNotEquals(a, PreferenceRevision.hash(List.of("LIKE:01", "DISLIKE:02")));
        assertNotEquals(a, PreferenceRevision.hash(List.of("DISLIKE:01", "DISLIKE:02", "CUSTOM:새우")), "선호를 비선호로 옮김");
        assertNotEquals(a, PreferenceRevision.hash(List.of("LIKE:01", "DISLIKE:02", "ALLERGY:03", "CUSTOM:새우")));
        assertEquals(64, PreferenceRevision.hash(List.of()).length());
    }
}
