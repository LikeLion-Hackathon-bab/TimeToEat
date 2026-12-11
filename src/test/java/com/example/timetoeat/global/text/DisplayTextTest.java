package com.example.timetoeat.global.text;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DisplayTextTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "​",            // 0폭 공백만
            "ㅤㅤ",      // 한글 채움 문자만
            "‍",            // 0폭 이음만
            "밥\n공지",           // 줄바꿈
            "밥\r먹",
            "밥\t먹",
            "밥\u0000",
            "관리자‮",       // 오른쪽→왼쪽 덮어쓰기
            "⁧밥⁩",     // 방향 격리
            "밥​먹",         // 글자 사이 0폭 공백
            "밥 먹",         // 줄 구분자
            "밥﻿",
            "   ",
            ""
    })
    void 보이지_않거나_화면을_흔드는_문자는_거절(String raw) {
        assertEquals(Optional.empty(), DisplayText.name(raw), escape(raw));
    }

    @Test
    void 결합_문자를_쌓은_이름은_거절() {
        assertEquals(Optional.empty(), DisplayText.name("a" + "́".repeat(20)));
        assertEquals(Optional.empty(), DisplayText.name("밥" + "̶".repeat(4)));
    }

    @Test
    void 이름이_50자를_넘으면_거절() {
        assertTrue(DisplayText.name("가".repeat(50)).isPresent());
        assertEquals(Optional.empty(), DisplayText.name("가".repeat(51)));
    }

    @Test
    void 보통_이름은_그대로_받는다() {
        assertEquals(Optional.of("김민준"), DisplayText.name(" 김민준 "));
        assertEquals(Optional.of("밥 먹댕"), DisplayText.name("밥 먹댕"));
        assertEquals(Optional.of("Zoë"), DisplayText.name("Zoë"));
        assertEquals(Optional.of("밥👍🏻"), DisplayText.name("밥👍🏻"));
        // 가족 이모지는 0폭 이음(U+200D)으로 묶인다
        String family = "👨‍👩‍👧";
        assertEquals(Optional.of("밥" + family), DisplayText.name("밥" + family));
        assertEquals(Optional.of("é"), DisplayText.name("é").map(s -> s.equals("é") ? "é" : s));
    }

    @Test
    void 풀어_쓴_한글은_모아_쓴_한글로_저장() {
        String nfd = "각"; // ㄱ+ㅏ+ㄱ
        assertEquals(Optional.of("각"), DisplayText.name(nfd));
    }

    @Test
    void 카카오_닉네임은_숨은_문자를_지우고_못_쓰면_기본_이름() {
        assertEquals("관리자", DisplayText.nameOrDefault("관리자‮", "기본"));
        assertEquals("밥공지", DisplayText.nameOrDefault("밥\n공지", "기본"));
        assertEquals("기본", DisplayText.nameOrDefault("​ㅤ", "기본"));
        assertEquals("기본", DisplayText.nameOrDefault(null, "기본"));
        assertEquals(50, DisplayText.nameOrDefault("가".repeat(80), "기본").length());
    }

    @Test
    void 소개는_줄바꿈을_두고_숨은_문자를_지운다() {
        assertEquals("안녕\n하세요", DisplayText.bio("안녕‮\n하세요​"));
        assertNull(DisplayText.bio(null));
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(c -> b.append(String.format("U+%04X ", c)));
        return b.toString();
    }
}
