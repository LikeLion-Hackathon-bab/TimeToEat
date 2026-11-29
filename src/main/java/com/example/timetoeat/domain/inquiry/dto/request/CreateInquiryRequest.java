package com.example.timetoeat.domain.inquiry.dto.request;

import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;

/** 길이·형식 검사는 앞뒤 공백을 뺀 값으로 서비스에서 한다. */
public record CreateInquiryRequest(
        InquiryCategory category,
        String title,
        String content,
        String replyEmail,
        String appVersion
) {}
