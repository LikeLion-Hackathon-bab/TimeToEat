package com.example.timetoeat.domain.inquiry.dto.admin;

/** 문의 답변(#826). 앞뒤 공백을 뺀 1~2000자. 줄바꿈은 둔다. */
public record AnswerInquiryRequest(String answer) {}
