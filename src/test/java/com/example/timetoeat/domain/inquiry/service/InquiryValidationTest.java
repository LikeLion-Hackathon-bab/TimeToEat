package com.example.timetoeat.domain.inquiry.service;

import com.example.timetoeat.domain.inquiry.dto.request.CreateInquiryRequest;
import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InquiryValidationTest {

    private static String code(CreateInquiryRequest r) {
        return assertThrows(CustomException.class, () -> InquiryService.validate(r)).getBaseError().getCode();
    }

    private static CreateInquiryRequest req(String title, String content, String email, String version) {
        return new CreateInquiryRequest(InquiryCategory.BUG, title, content, email, version);
    }

    @Test
    void trimsAndAcceptsBoundaryLengths() {
        var v = InquiryService.validate(req("  가나  ", "  " + "가".repeat(10) + "  ", "  ", null));
        assertEquals("가나", v.title());
        assertEquals("가".repeat(10), v.content());
        assertNull(v.replyEmail());
        assertNotNull(InquiryService.validate(req("가".repeat(60), "가".repeat(2000), "me@example.com", "1.2.3")));
        // 이모지는 한 글자로 센다(DB VARCHAR 글자 수와 같게)
        assertNotNull(InquiryService.validate(req("😀".repeat(60), "내용이 열 글자 이상입니다", null, null)));
    }

    @Test
    void rejectsOutOfRangeInput() {
        assertEquals("INVALID_INQUIRY_CATEGORY", code(new CreateInquiryRequest(null, "제목", "내용이 열 글자 이상입니다", null, null)));
        assertEquals("INVALID_INQUIRY_TITLE", code(req(" 가 ", "내용이 열 글자 이상입니다", null, null)));
        assertEquals("INVALID_INQUIRY_TITLE", code(req("가".repeat(61), "내용이 열 글자 이상입니다", null, null)));
        assertEquals("INVALID_INQUIRY_TITLE", code(req(null, "내용이 열 글자 이상입니다", null, null)));
        assertEquals("INVALID_INQUIRY_CONTENT", code(req("제목", "   " + "가".repeat(9) + "   ", null, null)));
        assertEquals("INVALID_INQUIRY_CONTENT", code(req("제목", "가".repeat(2001), null, null)));
        assertEquals("INVALID_INQUIRY_EMAIL", code(req("제목", "내용이 열 글자 이상입니다", "not-an-email", null)));
        assertEquals("INVALID_INQUIRY_EMAIL", code(req("제목", "내용이 열 글자 이상입니다", "a@b", null)));
        assertEquals("INVALID_INQUIRY_APP_VERSION", code(req("제목", "내용이 열 글자 이상입니다", null, "v".repeat(33))));
    }

    @Test
    void idempotencyKeyIsOptionalButBounded() {
        assertNull(InquiryService.normalizeKey(null));
        assertEquals("abc", InquiryService.normalizeKey(" abc "));
        assertEquals("k".repeat(64), InquiryService.normalizeKey("k".repeat(64)));
        assertThrows(CustomException.class, () -> InquiryService.normalizeKey("  "));
        assertThrows(CustomException.class, () -> InquiryService.normalizeKey("k".repeat(65)));
    }
}
