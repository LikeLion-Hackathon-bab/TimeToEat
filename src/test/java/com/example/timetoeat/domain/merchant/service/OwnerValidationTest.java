package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 사장님 웹 입력 검사(#805): 사업자번호 검증·HMAC, 글 길이·링크, 카카오 링크, 전화 */
class OwnerValidationTest {

    private static OwnerErrorCode errorOf(Runnable r) {
        CustomException e = assertThrows(CustomException.class, r::run);
        return (OwnerErrorCode) e.getBaseError();
    }

    @Test
    void 사업자번호_검증_숫자() {
        assertEquals("1234567891", BusinessNumber.normalize("123-45-67891").orElseThrow());
        assertEquals("2208123455", BusinessNumber.normalize(" 220 81 23455 ").orElseThrow());
        assertTrue(BusinessNumber.normalize("123-45-67890").isEmpty(), "검증 숫자 틀림");
        assertTrue(BusinessNumber.normalize("12345").isEmpty());
        assertTrue(BusinessNumber.normalize("abcdefghij").isEmpty());
        assertTrue(BusinessNumber.normalize(null).isEmpty());
        assertEquals("7891", BusinessNumber.last4("1234567891"));
    }

    @Test
    void HMAC_은_비밀값에_따라_다르고_원문을_담지_않는다() {
        BusinessNumber a = new BusinessNumber("secret-a");
        BusinessNumber b = new BusinessNumber("secret-b");
        String h = a.hash("1234567891");
        assertEquals(h, a.hash("1234567891"), "같은 번호는 같은 값(중복 확인)");
        assertNotEquals(h, b.hash("1234567891"), "비밀값이 다르면 다른 값");
        assertNotEquals(h, a.hash("2208123455"));
        assertEquals(64, h.length());
        assertFalse(h.contains("1234567891"));
    }

    @Test
    void 제목_본문_길이와_링크() {
        assertEquals("점심 할인", OwnerText.title("  점심 할인\n "));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.title("가")));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.title("가".repeat(61))));
        assertEquals("가".repeat(60), OwnerText.title("가".repeat(60)));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.body("   ")));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.body("나".repeat(1001))));
        assertEquals("첫 줄\n둘째 줄", OwnerText.body("첫 줄\n둘째 줄"));
        // 방향 바꾸기·0폭 문자는 지운다
        assertEquals("할인행사", OwnerText.title("할인‮행사​"));
        for (String s : new String[]{"https://a.b/c", "http://x", "www.shop", "주문은 abc.com 에서", "가게.kr 방문", "bit.ly/xyz"}) {
            assertEquals(OwnerErrorCode.LINK_NOT_ALLOWED, errorOf(() -> OwnerText.body(s)), s);
        }
        // 가격·시간 같은 점은 링크가 아니다
        assertEquals("1.5배 곱빼기 11.30 부터", OwnerText.body("1.5배 곱빼기 11.30 부터"));
    }

    @Test
    void 카카오_링크와_전화() {
        String[] p = OwnerText.kakaoPlace("http://place.map.kakao.com/12345678");
        assertEquals("12345678", p[0]);
        assertEquals("https://place.map.kakao.com/12345678", p[1]);
        assertArrayEquals(new String[]{null, null}, OwnerText.kakaoPlace(null));
        assertArrayEquals(new String[]{null, null}, OwnerText.kakaoPlace("  "));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.kakaoPlace("https://evil.com/12345678")));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.kakaoPlace("https://place.map.kakao.com/12a")));
        assertEquals("02-123-4567", OwnerText.phone(" 02-123-4567 "));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.phone("전화번호")));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.phone("123")));
        assertEquals(OwnerErrorCode.INVALID_INPUT, errorOf(() -> OwnerText.merchantName("​ ")));
        assertEquals("한빛국밥 마포점", OwnerText.merchantName(" 한빛국밥 마포점 "));
    }
}
