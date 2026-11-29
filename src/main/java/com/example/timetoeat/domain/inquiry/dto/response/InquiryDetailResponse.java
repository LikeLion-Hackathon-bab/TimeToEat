package com.example.timetoeat.domain.inquiry.dto.response;

import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;

import java.time.LocalDateTime;

public record InquiryDetailResponse(Long id, InquiryCategory category, String title, String content,
                                    String replyEmail, String appVersion, InquiryStatus status, String answer,
                                    LocalDateTime createdAt, LocalDateTime answeredAt) {
    public static InquiryDetailResponse from(Inquiry i) {
        return new InquiryDetailResponse(i.getId(), i.getCategory(), i.getTitle(), i.getContent(),
                i.getReplyEmail(), i.getAppVersion(), i.getStatus(), i.getAnswer(),
                i.getCreatedAt(), i.getAnsweredAt());
    }
}
