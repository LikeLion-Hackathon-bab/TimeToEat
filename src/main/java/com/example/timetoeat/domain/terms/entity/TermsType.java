package com.example.timetoeat.domain.terms.entity;

import lombok.Getter;

/**
 * 가입 때 받는 동의 항목과 공개 문서.
 * 개인정보 보호법 제22조: 동의 항목은 나눠서 받는다. 제23조: 알레르기(건강 정보)는 다른 동의와 따로 받는다.
 * 버전을 올리면 옛 버전 동의는 미동의로 본다. 필수 항목 버전을 올리면 모든 회원이 다시 동의해야 한다.
 */
@Getter
public enum TermsType {
    AGE_14("만 14세 이상이에요", true, true, "2026-11-29"),
    SERVICE("서비스 이용약관", true, true, "2026-11-29"),
    PRIVACY("개인정보 수집·이용 동의", true, true, "2026-11-29"),
    ALLERGY("알레르기 정보 수집·이용 동의", false, true, "2026-11-29"),
    MARKETING("광고성 정보 수신 동의", false, true, "2026-11-29"),
    /** 동의 대상이 아니라 누구나 볼 수 있게 공개하는 문서(법 제30조). */
    PRIVACY_POLICY("개인정보 처리방침", false, false, "2026-11-29");

    private final String title;
    private final boolean required;
    /** false 면 보기만 하는 문서. 동의를 저장하지 않는다. */
    private final boolean consent;
    private final String version;

    TermsType(String title, boolean required, boolean consent, String version) {
        this.title = title;
        this.required = required;
        this.consent = consent;
        this.version = version;
    }
}
