package com.example.timetoeat.domain.inquiry.dto.response;

import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;

import java.time.LocalDateTime;

public record InquiryCreatedResponse(Long id, InquiryStatus status, LocalDateTime createdAt) {
    public static InquiryCreatedResponse from(Inquiry i) {
        return new InquiryCreatedResponse(i.getId(), i.getStatus(), i.getCreatedAt());
    }
}
