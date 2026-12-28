package com.example.timetoeat.domain.inquiry.dto.admin;

import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;

import java.time.LocalDateTime;

/** 관리자 문의 목록 한 줄(#826). 내용은 상세에서 본다. */
public record AdminInquiryItem(Long id, Long memberId, String memberName, InquiryCategory category, String title,
                               InquiryStatus status, LocalDateTime createdAt, LocalDateTime answeredAt) {}
