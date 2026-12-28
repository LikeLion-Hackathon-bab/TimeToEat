package com.example.timetoeat.domain.inquiry.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 문의 답변 적기(#826): 처음 답하면 시각을 남기고, 다시 적으면 글만 고친다. */
class InquiryAnswerTest {

    private static Inquiry inquiry() {
        return Inquiry.builder().member(mock(MemberEntity.class)).category(InquiryCategory.BUG)
                .title("앱이 멈춰요").content("사진을 올리면 앱이 멈춥니다.").build();
    }

    @Test
    void firstAnswerMarksAnsweredWithTime() {
        var i = inquiry();
        var at = LocalDateTime.of(2026, 12, 26, 10, 0);
        assertThat(i.getStatus()).isEqualTo(InquiryStatus.RECEIVED);

        assertThat(i.answer("확인해서 고쳤어요.", at)).isTrue();
        assertThat(i.getStatus()).isEqualTo(InquiryStatus.ANSWERED);
        assertThat(i.getAnswer()).isEqualTo("확인해서 고쳤어요.");
        assertThat(i.getAnsweredAt()).isEqualTo(at);
    }

    @Test
    void secondAnswerEditsTextButKeepsFirstTime() {
        var i = inquiry();
        var first = LocalDateTime.of(2026, 12, 26, 10, 0);
        i.answer("확인 중이에요.", first);

        assertThat(i.answer("다음 업데이트에서 고쳐요.", first.plusHours(3))).isFalse();
        assertThat(i.getAnswer()).isEqualTo("다음 업데이트에서 고쳐요.");
        assertThat(i.getAnsweredAt()).isEqualTo(first);
    }
}
