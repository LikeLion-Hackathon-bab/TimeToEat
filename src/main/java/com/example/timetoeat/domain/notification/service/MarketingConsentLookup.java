package com.example.timetoeat.domain.notification.service;

/**
 * 광고성 알림 수신 동의 여부(정보통신망법 제50조).
 * 동의 기록은 약관 동의 기능(member_agreement 의 MARKETING)이 가진다. 그쪽이 이 인터페이스를 구현한 빈을 두면 된다.
 * 빈이 없으면 알림 쪽은 모두 동의하지 않은 것으로 본다.
 */
public interface MarketingConsentLookup {
    boolean agreed(Long memberId);
}
