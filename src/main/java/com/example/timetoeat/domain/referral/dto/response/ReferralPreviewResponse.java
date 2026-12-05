package com.example.timetoeat.domain.referral.dto.response;

/**
 * 초대 링크 도착 화면(로그인 전)에 보일 내용. 초대한 사람 닉네임과 코드 상태만 준다(사진·id 없음).
 * status: VALID(가입하면 등록됨) | USED(이미 누가 씀) | EXPIRED(기한 지남)
 */
public record ReferralPreviewResponse(String inviterName, String status) {}
