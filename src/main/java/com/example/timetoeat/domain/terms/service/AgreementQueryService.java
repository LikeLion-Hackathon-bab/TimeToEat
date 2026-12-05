package com.example.timetoeat.domain.terms.service;

import com.example.timetoeat.domain.terms.dto.response.AgreementStatusResponse;
import com.example.timetoeat.domain.terms.entity.MemberAgreement;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.exception.TermsErrorCode;
import com.example.timetoeat.domain.terms.repository.MemberAgreementRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** 회원의 지금 동의 상태를 읽는다. 다른 기능(가입 저장, 알레르기 저장, 광고 알림)이 여기서 확인한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgreementQueryService {

    private final MemberAgreementRepository repository;

    /**
     * 약관 동의 확인을 켤지. 기본은 켬. 새 Client(약관 화면)보다 서버가 먼저 배포될 때만 잠깐 false 로 둔다.
     * 끄면 가입 저장·알레르기 저장에서 동의를 확인하지 않는다(동의 기록 API는 그대로 동작).
     * 알레르기 공개 범위(AllergyVisibility, 조율방 메뉴 제외)는 이 값과 상관없이 동의한 회원 것만 남에게 보낸다.
     */
    @Value("${app.terms.enforce:true}")
    private boolean enforce = true;

    public AgreementStatusResponse status(Long memberId) {
        Map<TermsType, MemberAgreement> latest = latest(memberId);
        var items = Arrays.stream(TermsType.values())
                .filter(TermsType::isConsent)
                .map(t -> {
                    MemberAgreement a = latest.get(t);
                    boolean agreed = a != null && a.agreesToCurrent();
                    return new AgreementStatusResponse.Item(t.name(), t.getTitle(), t.isRequired(), t.getVersion(),
                            agreed, a != null && a.isAgreed() ? a.getTermsVersion() : null,
                            a != null ? a.getCreatedAt() : null);
                })
                .toList();
        boolean allRequired = items.stream().allMatch(i -> !i.required() || i.agreed());
        return new AgreementStatusResponse(allRequired, items);
    }

    /** 지금 버전에 동의했는지 */
    public boolean isAgreed(Long memberId, TermsType type) {
        return Optional.ofNullable(latest(memberId).get(type)).map(MemberAgreement::agreesToCurrent).orElse(false);
    }

    /** 여러 회원 중 이 항목을 지금 버전으로 동의한 회원 id. {@link #isAgreed}와 같은 기준(마지막 줄). 쿼리 1번. */
    public java.util.Set<Long> agreedMembers(java.util.Collection<Long> memberIds, TermsType type) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        if (memberIds == null || memberIds.isEmpty()) return out;
        for (MemberAgreement a : repository.findLatestOfMembers(memberIds)) {
            if (a.getTermsType() == type && a.agreesToCurrent()) out.add(a.getMember().getId());
        }
        return out;
    }

    /** 지금 버전에 동의한 시각. 동의하지 않았으면 비어 있다. */
    public Optional<LocalDateTime> agreedAt(Long memberId, TermsType type) {
        return Optional.ofNullable(latest(memberId).get(type))
                .filter(MemberAgreement::agreesToCurrent)
                .map(MemberAgreement::getCreatedAt);
    }

    /** 필수 항목을 모두 지금 버전으로 동의하지 않았으면 400 */
    public void requireRequiredAgreed(Long memberId) {
        if (!enforce) return;
        if (!status(memberId).allRequiredAgreed()) {
            throw new CustomException(TermsErrorCode.REQUIRED_TERMS_NOT_AGREED);
        }
    }

    /** 알레르기 정보를 저장하기 전에. 별도 동의가 없으면 400 */
    public void requireAllergyConsent(Long memberId) {
        if (!enforce) return;
        if (!isAgreed(memberId, TermsType.ALLERGY)) {
            throw new CustomException(TermsErrorCode.ALLERGY_CONSENT_REQUIRED);
        }
    }

    Map<TermsType, MemberAgreement> latest(Long memberId) {
        Map<TermsType, MemberAgreement> map = new EnumMap<>(TermsType.class);
        for (MemberAgreement a : repository.findLatestOfMember(memberId)) {
            map.put(a.getTermsType(), a);
        }
        return map;
    }
}
