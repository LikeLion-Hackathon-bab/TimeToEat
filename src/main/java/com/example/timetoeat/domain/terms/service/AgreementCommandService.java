package com.example.timetoeat.domain.terms.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.dto.request.AgreementRequest;
import com.example.timetoeat.domain.terms.dto.response.AgreementStatusResponse;
import com.example.timetoeat.domain.terms.entity.MemberAgreement;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.exception.TermsErrorCode;
import com.example.timetoeat.domain.terms.repository.MemberAgreementRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AgreementCommandService {

    private final MemberAgreementRepository repository;
    private final MemberJpaRepository memberRepository;
    private final AgreementQueryService queryService;
    private final PreferenceCommandService preferenceCommandService;
    private final Clock clock;

    /**
     * 동의·철회를 저장한다. 하나라도 틀리면 아무것도 저장하지 않는다.
     * - 지금 버전과 다른 버전을 보내면 409(그사이 약관이 바뀜).
     * - 필수 항목 철회는 400(탈퇴로만 철회).
     * - 동의(agreed=true)가 하나라도 있는데 저장 뒤 필수 항목이 빠져 있으면 400. 첫 동의는 필수 항목을 한 번에 보내야 한다.
     *   선택 항목 철회만 담은 요청은 필수 동의와 상관없이 언제나 받는다(철회는 동의보다 쉬워야 한다, 정보통신망법 제50조).
     * - 지금 상태와 같은 값은 새 줄을 만들지 않는다(두 번 눌러도 기록 한 줄).
     * - 알레르기 동의를 철회하면 저장된 알레르기를 지운다.
     */
    @Transactional
    public AgreementStatusResponse record(Long memberId, AgreementRequest request) {
        // 같은 회원의 동시 요청이 같은 줄을 두 번 쌓지 않게 회원 행을 잠근다.
        MemberEntity member = memberRepository.findByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        Set<TermsType> seen = EnumSet.noneOf(TermsType.class);
        for (AgreementRequest.Item item : request.agreements()) {
            TermsType type = item.type();
            if (!type.isConsent()) throw new CustomException(TermsErrorCode.NOT_CONSENT_TERMS);
            if (!seen.add(type)) throw new CustomException(TermsErrorCode.DUPLICATED_TERMS);
            if (!type.getVersion().equals(item.version())) {
                throw new CustomException(TermsErrorCode.TERMS_VERSION_MISMATCH);
            }
            if (type.isRequired() && !item.agreed()) {
                throw new CustomException(TermsErrorCode.REQUIRED_TERMS_CANNOT_WITHDRAW);
            }
        }

        Map<TermsType, MemberAgreement> latest = queryService.latest(memberId);
        boolean agreesToSomething = request.agreements().stream().anyMatch(AgreementRequest.Item::agreed);
        for (TermsType type : TermsType.values()) {
            if (!agreesToSomething || !type.isRequired()) continue;
            MemberAgreement before = latest.get(type);
            boolean already = before != null && before.agreesToCurrent();
            boolean sending = request.agreements().stream().anyMatch(i -> i.type() == type && i.agreed());
            if (!already && !sending) throw new CustomException(TermsErrorCode.REQUIRED_TERMS_NOT_AGREED);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        for (AgreementRequest.Item item : request.agreements()) {
            MemberAgreement before = latest.get(item.type());
            boolean same = before != null && before.isAgreed() == item.agreed()
                    && before.getTermsVersion().equals(item.version());
            if (same) continue;
            repository.save(new MemberAgreement(member, item.type(), item.version(), item.agreed(), now));
            if (item.type() == TermsType.ALLERGY && !item.agreed()) {
                preferenceCommandService.clearAllergies(memberId);
            }
        }
        repository.flush();
        return queryService.status(memberId);
    }
}
