package com.example.timetoeat.domain.terms.dto.response;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 내 동의 상태. agreed 는 지금 버전에 동의했을 때만 true.
 * changedAt 은 마지막으로 동의·철회한 시각(KST). 광고성 정보 수신 동의·철회 결과를 알릴 때 쓴다(정보통신망법 제50조).
 */
public record AgreementStatusResponse(boolean allRequiredAgreed, List<Item> items) {

    public record Item(String type, String title, boolean required, String currentVersion,
                       boolean agreed, String agreedVersion, LocalDateTime changedAt) {
    }
}
