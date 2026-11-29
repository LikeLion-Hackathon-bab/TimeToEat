package com.example.timetoeat.domain.inquiry.dto.response;

import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;

import java.time.LocalDateTime;

public record InquirySummaryResponse(Long id, InquiryCategory category, String title, InquiryStatus status,
                                     LocalDateTime createdAt, LocalDateTime answeredAt) {
    public static InquirySummaryResponse from(Inquiry i) {
        return new InquirySummaryResponse(i.getId(), i.getCategory(), i.getTitle(), i.getStatus(),
                i.getCreatedAt(), i.getAnsweredAt());
    }
}
