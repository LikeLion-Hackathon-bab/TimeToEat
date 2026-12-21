package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.merchant.dto.OwnerDtos.*;
import com.example.timetoeat.domain.merchant.entity.*;
import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.domain.merchant.repository.MerchantRepository;
import com.example.timetoeat.domain.merchant.repository.MerchantStaffRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerApplicationRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 사장님 가게 신청·내 상태·가게 정보 고치기(#805).
 * 신청하면 PENDING 가게와 신청 한 줄을 만든다. 거절 뒤 다시 신청하면 가게 줄은 다시 쓰고 신청 줄만 늘린다(#817). 운영자가 승인하면 회원이 그 가게에 연결된다(AdminOwnerService).
 * 같은 회원의 동시 신청은 회원 행 잠금으로 한 줄로 세운다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class OwnerApplicationService {

    /** 사장님 이용 약관 버전. 약관 문구를 바꾸면 올린다 */
    public static final String TERMS_VERSION = "owner-2026-12-13";

    private final MemberJpaRepository members;
    private final MerchantRepository merchants;
    private final MerchantStaffRepository staffs;
    private final OwnerApplicationRepository applications;
    private final BusinessNumber businessNumber;
    private final BusinessStatusChecker statusChecker;
    private final OwnerAccess access;

    public OwnerMe apply(Long meId, ApplyRequest req) {
        if (req == null) throw new CustomException(OwnerErrorCode.INVALID_INPUT);
        members.findByIdForUpdate(meId).orElseThrow(() -> new CustomException(OwnerErrorCode.INVALID_INPUT));
        if (staffs.findByMemberId(meId).isPresent()) throw new CustomException(OwnerErrorCode.ALREADY_OWNER);
        if (applications.existsByMemberIdAndStatus(meId, OwnerApplicationStatus.PENDING))
            throw new CustomException(OwnerErrorCode.APPLICATION_PENDING);
        if (!Boolean.TRUE.equals(req.termsAgreed())) throw new CustomException(OwnerErrorCode.TERMS_REQUIRED);

        String name = OwnerText.merchantName(req.merchantName());
        String address = OwnerText.address(req.address());
        String phone = OwnerText.phone(req.phone());
        String[] place = OwnerText.kakaoPlace(req.kakaoPlaceUrl());
        String number = BusinessNumber.normalize(req.businessNumber())
                .orElseThrow(() -> new CustomException(OwnerErrorCode.INVALID_BUSINESS_NUMBER));
        // 등록증은 공개 주소가 아닌 비공개 키로만 받는다. 본인이 올린 것만(30일 뒤 지울 때 남의 파일을 건드리지 않게, #805)
        String photo = UploadKeys.ownerDoc(req.certificateImageKey(), meId)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.IMAGE_NOT_ALLOWED));
        String status = statusChecker.check(number);
        if (BusinessStatusChecker.CLOSED.equals(status)) throw new CustomException(OwnerErrorCode.BUSINESS_CLOSED);

        Merchant merchant = reusableMerchant(meId)
                .map(m -> {
                    m.reapply(name, address, phone, place[0], place[1]);
                    return m;
                })
                .orElseGet(() -> merchants.save(Merchant.applied(name, address, phone, place[0], place[1])));
        applications.save(new OwnerApplication(meId, merchant, businessNumber.hash(number), BusinessNumber.last4(number),
                photo, status == null ? BusinessStatusChecker.UNCHECKED : status, TERMS_VERSION));
        return me(meId);
    }

    /**
     * 거절 뒤 다시 신청하면 지난 신청의 가게 줄을 다시 쓴다(FX-17). 신청 기록은 신청마다 한 줄씩 남는다.
     * 회원 행을 잠근 뒤라 같은 회원의 두 신청이 같은 가게를 동시에 고치지 않는다.
     */
    private Optional<Merchant> reusableMerchant(Long meId) {
        return applications.findLatestByMemberId(meId)
                .filter(a -> a.getStatus() == OwnerApplicationStatus.REJECTED)
                .map(OwnerApplication::getMerchant)
                .filter(Merchant::canReapply);
    }

    @Transactional(readOnly = true)
    public OwnerMe me(Long meId) {
        var staff = staffs.findByMemberId(meId);
        var latest = applications.findLatestByMemberId(meId);
        ApplicationView app = latest.map(ApplicationView::from).orElse(null);
        if (staff.isPresent()) {
            Merchant m = staff.get().getMerchant();
            String state = m.getStatus() == MerchantStatus.SUSPENDED ? "SUSPENDED"
                    : m.getStatus() == MerchantStatus.APPROVED ? "APPROVED" : m.getStatus().name();
            return new OwnerMe(state, MerchantView.from(m), app);
        }
        if (latest.isEmpty()) return new OwnerMe("NONE", null, null);
        return new OwnerMe(latest.get().getStatus().name(), MerchantView.from(latest.get().getMerchant()), app);
    }

    /** 승인된 가게의 이름·주소·전화·카카오 링크 고치기 */
    public MerchantView changeMerchant(Long meId, MerchantInfoRequest req) {
        if (req == null) throw new CustomException(OwnerErrorCode.INVALID_INPUT);
        Merchant m = access.approvedMerchant(meId);
        String[] place = OwnerText.kakaoPlace(req.kakaoPlaceUrl());
        m.changeInfo(OwnerText.merchantName(req.name()), OwnerText.address(req.address()), OwnerText.phone(req.phone()),
                place[0], place[1]);
        return MerchantView.from(m);
    }
}
