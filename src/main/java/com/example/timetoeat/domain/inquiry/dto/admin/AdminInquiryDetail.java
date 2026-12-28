package com.example.timetoeat.domain.inquiry.dto.admin;

import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;

import java.time.LocalDateTime;

/** 관리자 문의 상세(#826). 답장 메일은 운영자가 따로 연락할 때만 쓴다(자동 메일 없음). */
public record AdminInquiryDetail(Long id, Long memberId, String memberName, InquiryCategory category, String title,
                                 String content, String replyEmail, String appVersion, InquiryStatus status,
                                 String answer, LocalDateTime createdAt, LocalDateTime answeredAt) {}
