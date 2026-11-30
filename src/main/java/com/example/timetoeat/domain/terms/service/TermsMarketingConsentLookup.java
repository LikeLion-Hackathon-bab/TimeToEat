package com.example.timetoeat.domain.terms.service;

import com.example.timetoeat.domain.notification.service.MarketingConsentLookup;
import com.example.timetoeat.domain.terms.entity.TermsType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 광고 알림을 보낼지 판단할 때 약관 동의 기록(MARKETING)을 읽는다.
 * 지금 버전에 동의한 경우만 동의로 본다. 버전이 바뀌면 다시 동의해야 광고를 받는다.
 */
@Component
@RequiredArgsConstructor
public class TermsMarketingConsentLookup implements MarketingConsentLookup {

    private final AgreementQueryService agreements;

    @Override
    public boolean agreed(Long memberId) {
        return agreements.isAgreed(memberId, TermsType.MARKETING);
    }
}
