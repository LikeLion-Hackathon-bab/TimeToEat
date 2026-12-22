package com.example.timetoeat.domain.merchant.dto;

import com.example.timetoeat.domain.merchant.entity.Merchant;
import com.example.timetoeat.domain.merchant.entity.OwnerApplication;
import com.example.timetoeat.domain.merchant.entity.OwnerNews;
import com.example.timetoeat.domain.notification.entity.NotificationType;

import java.time.LocalDateTime;

/** 사장님 웹 API 요청·응답(#805). 계약 문서: 사장님 웹 API.md */
public final class OwnerDtos {
    private OwnerDtos() {
    }

    public record ApplyRequest(String merchantName, String address, String phone, String kakaoPlaceUrl,
                               String businessNumber, String certificateImageKey, Boolean termsAgreed) {}

    public record MerchantInfoRequest(String name, String address, String phone, String kakaoPlaceUrl) {}

    public record MerchantView(Long id, String name, String address, String phone, String kakaoPlaceId, String kakaoPlaceUrl,
                               String status, LocalDateTime approvedAt) {
        public static MerchantView from(Merchant m) {
            return new MerchantView(m.getId(), m.getName(), m.getAddress(), m.getPhone(), m.getKakaoPlaceId(),
                    m.getKakaoPlaceUrl(), m.getStatus().name(), m.getApprovedAt());
        }

        /**
         * 관리자 신청 목록용: 이름·주소·전화·링크는 그 신청 때 적은 값(#819), 번호·상태는 지금 가게.
         * 값을 남기기 전 신청이면 지금 가게 값을 쓴다
         */
        public static MerchantView submitted(OwnerApplication a) {
            Merchant m = a.getMerchant();
            if (a.getSubmittedName() == null) return from(m);
            String placeUrl = a.getSubmittedKakaoPlaceUrl();
            // 링크는 늘 https://place.map.kakao.com/{장소 id} 로 맞춰 저장한다(OwnerText.kakaoPlace)
            String placeId = placeUrl == null ? null : placeUrl.substring(placeUrl.lastIndexOf('/') + 1);
            return new MerchantView(m.getId(), a.getSubmittedName(), a.getSubmittedAddress(), a.getSubmittedPhone(),
                    placeId, placeUrl, m.getStatus().name(), m.getApprovedAt());
        }
    }

    public record ApplicationView(Long id, String status, String businessNumberLast4, String businessStatus,
                                  String decisionReason, LocalDateTime createdAt, LocalDateTime decidedAt) {
        public static ApplicationView from(OwnerApplication a) {
            return new ApplicationView(a.getId(), a.getStatus().name(), a.getBusinessNumberLast4(), a.getBusinessStatus(),
                    a.getDecisionReason(), a.getCreatedAt(), a.getDecidedAt());
        }
    }

    /** state: NONE(신청 없음) PENDING REJECTED APPROVED SUSPENDED */
    public record OwnerMe(String state, MerchantView merchant, ApplicationView application) {}

    public record NewsRequest(NotificationType kind, String title, String body, String imageUrl,
                              LocalDateTime startAt, LocalDateTime endAt, Long version) {}

    /** live: 지금 사용자 앱에 보이는지(게시 중·기간 안·가게 승인) */
    public record NewsView(Long id, NotificationType kind, String title, String body, String imageUrl,
                           LocalDateTime startAt, LocalDateTime endAt, String status, String hiddenReason, Long version,
                           boolean live, LocalDateTime createdAt, LocalDateTime updatedAt) {
        public static NewsView from(OwnerNews n, LocalDateTime now) {
            boolean live = "POSTED".equals(n.getStatus().name()) && n.getMerchant().isApproved()
                    && !n.getStartAt().isAfter(now) && n.getEndAt().isAfter(now);
            return new NewsView(n.getId(), n.getKind(), n.getTitle(), n.getBody(), n.getImageUrl(), n.getStartAt(), n.getEndAt(),
                    n.getStatus().name(), n.getHiddenReason(), n.getVersion(), live, n.getCreatedAt(), n.getUpdatedAt());
        }
    }

    /** 등록증을 잠깐 볼 수 있는 서명 주소. 화면을 열 때마다 새로 받는다(expiresIn 초) */
    public record CertificateView(String url, int expiresIn) {}

    public record DecisionRequest(Boolean approve, String reason) {}

    public record ReasonRequest(String reason) {}

    public record AdminApplicationItem(Long id, Long memberId, String memberName, MerchantView merchant,
                                       String businessNumberLast4, String businessStatus, long sameBusinessCount,
                                       boolean hasCertificate, boolean certificatePurged, String termsVersion,
                                       String status, String decisionReason, LocalDateTime createdAt,
                                       LocalDateTime decidedAt, Long decidedBy) {}

    public record AdminNewsItem(Long id, Long merchantId, String merchantName, String merchantStatus, Long authorId,
                                NotificationType kind, String title, String body, String imageUrl,
                                LocalDateTime startAt, LocalDateTime endAt, String status, String hiddenReason,
                                LocalDateTime createdAt) {
        public static AdminNewsItem from(OwnerNews n) {
            Merchant m = n.getMerchant();
            return new AdminNewsItem(n.getId(), m.getId(), m.getName(), m.getStatus().name(), n.getAuthorId(), n.getKind(),
                    n.getTitle(), n.getBody(), n.getImageUrl(), n.getStartAt(), n.getEndAt(), n.getStatus().name(),
                    n.getHiddenReason(), n.getCreatedAt());
        }
    }
}
