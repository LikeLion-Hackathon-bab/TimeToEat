package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient;
import com.example.timetoeat.domain.merchant.dto.OwnerDtos.*;
import com.example.timetoeat.domain.merchant.entity.*;
import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.domain.merchant.repository.MerchantRepository;
import com.example.timetoeat.domain.merchant.repository.MerchantStaffRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerApplicationRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerNewsRepository;
import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.moderation.entity.ModerationActionType;
import com.example.timetoeat.domain.moderation.exception.ModerationErrorCode;
import com.example.timetoeat.domain.moderation.repository.ModerationActionRepository;
import com.example.timetoeat.domain.moderation.service.AdminGuard;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 운영자: 사장님 신청 승인·반려, 사장님 소식 내리기, 가게 정지·해제(#805).
 * 모든 조치는 관리자 조치 기록(moderation_action)에 남긴다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminOwnerService {
    private static final int MAX_PAGE = 100;

    private final AdminGuard adminGuard;
    private final OwnerApplicationRepository applications;
    private final OwnerNewsRepository news;
    private final MerchantRepository merchants;
    private final MerchantStaffRepository staffs;
    private final MemberJpaRepository members;
    private final ModerationActionRepository actions;
    private final WithdrawnPhotoClient photos;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Page<AdminApplicationItem> applications(Long adminId, OwnerApplicationStatus status, int page, int size) {
        adminGuard.requireAdmin(adminId);
        Page<OwnerApplication> rows = applications.findForAdmin(status, pageOf(page, size));
        Map<Long, String> names = members.findAllById(rows.stream().map(OwnerApplication::getMemberId).distinct().toList())
                .stream().collect(Collectors.toMap(MemberEntity::getId, MemberEntity::getUsername, (a, b) -> a));
        return rows.map(a -> item(a, names.get(a.getMemberId())));
    }

    public AdminApplicationItem decide(Long adminId, Long applicationId, DecisionRequest req) {
        adminGuard.requireAdmin(adminId);
        if (req == null || req.approve() == null) throw new CustomException(OwnerErrorCode.INVALID_INPUT);
        String reason = OwnerText.reason(req.reason());
        boolean approve = req.approve();
        if (!approve && reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        OwnerApplication a = applications.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.APPLICATION_NOT_FOUND));
        if (!a.isPending()) throw new CustomException(OwnerErrorCode.APPLICATION_DECIDED);
        LocalDateTime now = LocalDateTime.now(clock);
        Merchant m = a.getMerchant();
        MemberEntity member = members.findByIdForUpdate(a.getMemberId()).orElse(null);
        if (approve) {
            if (member == null || !member.isActive() || staffs.findByMemberId(member.getId()).isPresent())
                throw new CustomException(OwnerErrorCode.APPLICANT_UNAVAILABLE);
            m.approve(adminId, now);
            staffs.save(new MerchantStaff(m, member));
        } else {
            m.reject();
        }
        a.decide(approve, reason, adminId, now);
        log(adminId, approve ? ModerationActionType.OWNER_APPROVE : ModerationActionType.OWNER_REJECT,
                ReportTargetType.MERCHANT, m.getId(), "PENDING", m.getStatus().name(), reason, now);
        applications.flush();
        return item(a, member == null ? null : member.getUsername());
    }

    /**
     * 등록증 사진을 5분 동안 볼 수 있는 주소(#805 FX-16). 공개 주소는 어디에도 남기지 않는다.
     * 누가 언제 열었는지 관리자 조치 기록에 남긴다(개인정보 접근 기록).
     */
    // Socket 을 기다리는 동안 DB 연결을 잡지 않는다. 기록 저장은 저장소의 자체 트랜잭션으로 한다
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public CertificateView certificate(Long adminId, Long applicationId) {
        adminGuard.requireAdmin(adminId);
        OwnerApplication a = applications.findById(applicationId)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.APPLICATION_NOT_FOUND));
        String key = UploadKeys.ownerDoc(a.getCertificateImageKey(), a.getMemberId())
                .orElseThrow(() -> new CustomException(OwnerErrorCode.CERTIFICATE_GONE));
        var signed = photos.ownerDocUrl(a.getMemberId(), key)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.CERTIFICATE_UNAVAILABLE));
        log(adminId, ModerationActionType.OWNER_CERT_VIEW, ReportTargetType.MERCHANT, a.getMerchant().getId(),
                null, null, "application " + a.getId(), LocalDateTime.now(clock));
        return new CertificateView(signed.url(), signed.expiresIn());
    }

    @Transactional(readOnly = true)
    public Page<AdminNewsItem> news(Long adminId, OwnerNewsStatus status, int page, int size) {
        adminGuard.requireAdmin(adminId);
        return news.findForAdmin(status, pageOf(page, size)).map(AdminNewsItem::from);
    }

    public AdminNewsItem hideNews(Long adminId, Long newsId, ReasonRequest req) {
        adminGuard.requireAdmin(adminId);
        String reason = requireReason(req);
        OwnerNews n = news.findById(newsId)
                .filter(x -> x.getStatus() != OwnerNewsStatus.DELETED)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.NEWS_NOT_FOUND));
        String before = n.getStatus().name();
        n.hide(reason);
        news.flush();
        log(adminId, ModerationActionType.OWNER_NEWS_HIDE, ReportTargetType.OWNER_NEWS, n.getId(), before, "HIDDEN", reason,
                LocalDateTime.now(clock));
        return AdminNewsItem.from(n);
    }

    public MerchantView suspendMerchant(Long adminId, Long merchantId, ReasonRequest req) {
        return changeMerchant(adminId, merchantId, req, true);
    }

    public MerchantView activateMerchant(Long adminId, Long merchantId, ReasonRequest req) {
        return changeMerchant(adminId, merchantId, req, false);
    }

    private MerchantView changeMerchant(Long adminId, Long merchantId, ReasonRequest req, boolean suspend) {
        adminGuard.requireAdmin(adminId);
        String reason = requireReason(req);
        Merchant m = merchants.findByIdForUpdate(merchantId)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.MERCHANT_NOT_FOUND));
        MerchantStatus before = m.getStatus();
        if (suspend) {
            if (before != MerchantStatus.APPROVED && before != MerchantStatus.SUSPENDED)
                throw new CustomException(ModerationErrorCode.ACTION_NOT_ALLOWED);
            m.suspend();
        } else {
            if (before != MerchantStatus.SUSPENDED)
                throw new CustomException(ModerationErrorCode.ACTION_NOT_ALLOWED);
            m.activate();
            if (m.getStatus() != MerchantStatus.APPROVED) throw new CustomException(ModerationErrorCode.ACTION_NOT_ALLOWED);
        }
        log(adminId, suspend ? ModerationActionType.MERCHANT_SUSPEND : ModerationActionType.MERCHANT_ACTIVATE,
                ReportTargetType.MERCHANT, m.getId(), before.name(), m.getStatus().name(), reason, LocalDateTime.now(clock));
        merchants.flush();
        return MerchantView.from(m);
    }

    private AdminApplicationItem item(OwnerApplication a, String memberName) {
        return new AdminApplicationItem(a.getId(), a.getMemberId(), memberName, MerchantView.from(a.getMerchant()),
                a.getBusinessNumberLast4(), a.getBusinessStatus(),
                applications.countSameBusiness(a.getBusinessNumberHash(), a.getId()),
                a.getCertificateImageKey() != null, a.getCertificatePurgedAt() != null, a.getTermsVersion(), a.getStatus().name(),
                a.getDecisionReason(), a.getCreatedAt(), a.getDecidedAt(), a.getDecidedBy());
    }

    private static String requireReason(ReasonRequest req) {
        String reason = OwnerText.reason(req == null ? null : req.reason());
        if (reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        return reason;
    }

    private static PageRequest pageOf(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE));
    }

    private void log(Long adminId, ModerationActionType type, ReportTargetType targetType, Long targetId,
                     String before, String after, String reason, LocalDateTime now) {
        actions.save(new ModerationAction(adminId, type, targetType, targetId, null, before, after, reason, now));
    }
}
