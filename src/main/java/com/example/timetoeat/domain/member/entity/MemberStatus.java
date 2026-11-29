package com.example.timetoeat.domain.member.entity;

/**
 * 회원 상태. ACTIVE 가 아니면 토큰이 있어도 API 를 쓸 수 없다(JwtVerificationFilter, JwtService.reissue).
 * - SUSPENDED: 신고 처리로 운영자가 정지한 회원. 다시 ACTIVE 로 돌릴 수 있다.
 * - WITHDRAWN: 스스로 탈퇴한 회원. 개인정보는 지우고 행만 남긴다(글·댓글의 작성자 표시와 외래키 때문). 되돌리지 않는다.
 */
public enum MemberStatus {
    ACTIVE,
    SUSPENDED,
    WITHDRAWN
}
