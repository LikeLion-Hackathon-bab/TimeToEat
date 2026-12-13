package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.entity.Merchant;
import com.example.timetoeat.domain.merchant.entity.MerchantStatus;
import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.domain.merchant.repository.MerchantStaffRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사장님 권한(#805). 따로 역할을 두지 않고, 승인된 가게에 연결된 회원(merchant_staff)을 사장님으로 본다.
 * 정지된 회원은 MemberStatusGuard 가 모든 API 에서 먼저 막는다. 정지된 가게는 여기서 막는다.
 */
@Component
@RequiredArgsConstructor
public class OwnerAccess {
    private final MerchantStaffRepository staffs;

    /** 내가 쓸 수 있는 승인된 가게 */
    public Merchant approvedMerchant(Long memberId) {
        if (memberId == null) throw new CustomException(OwnerErrorCode.NOT_APPROVED);
        Merchant m = staffs.findByMemberId(memberId)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.NOT_APPROVED)).getMerchant();
        if (m.getStatus() == MerchantStatus.SUSPENDED) throw new CustomException(OwnerErrorCode.MERCHANT_SUSPENDED);
        if (m.getStatus() != MerchantStatus.APPROVED) throw new CustomException(OwnerErrorCode.NOT_APPROVED);
        return m;
    }
}
