package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.referral.dto.response.ReferralPreviewResponse;
import com.example.timetoeat.domain.referral.exception.ReferralErrorCode;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

/**
 * 초대 링크 미리보기(A-08). 링크를 연 사람이 로그인 전에 "누가 초대했는지"를 본다.
 * 코드는 32자 10자리(2^50)라 훑어서 찾기 어렵다. 그래도 닉네임과 상태만 준다.
 * 탈퇴·정지한 사람의 코드는 없는 코드와 같게 답한다(등록도 할 수 없다).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReferralPreviewService {
    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{4,16}");

    private final ReferralCodeRepository referralRepo;
    private final Clock clock;

    public ReferralPreviewResponse preview(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase();
        if (!CODE.matcher(code).matches()) throw new CustomException(ReferralErrorCode.CODE_NOT_FOUND);
        var entity = referralRepo.findByCode(code)
                .filter(r -> r.getInviter().getStatus() == MemberStatus.ACTIVE)
                .orElseThrow(() -> new CustomException(ReferralErrorCode.CODE_NOT_FOUND));
        String status = entity.isUsed() ? "USED" : entity.isExpired(LocalDateTime.now(clock)) ? "EXPIRED" : "VALID";
        return new ReferralPreviewResponse(entity.getInviter().getUsername(), status);
    }
}
