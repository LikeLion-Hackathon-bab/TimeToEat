package com.example.timetoeat.domain.merchant.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 가게(가맹점). 쿠폰을 받아 주고(#355), 사장님 웹에서 동네소식을 쓴다(#805).
 * 이름·주소·전화는 사장님이 직접 적은 값만 둔다. 카카오 장소 검색 결과는 저장하지 않고 장소 id 와 링크만 둔다.
 * 열 형식은 db/coupon_redemption.sql, db/owner_web.sql 과 같다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "merchant", indexes = @Index(name = "idx_merchant_status", columnList = "status"))
public class Merchant extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "address", length = 200)
    private String address;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "kakao_place_id", length = 20)
    private String kakaoPlaceId;

    @Column(name = "kakao_place_url", length = 100)
    private String kakaoPlaceUrl;

    // 예전에 SQL 로 넣은 가맹점은 승인된 것으로 본다
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'APPROVED'")
    @Column(name = "status", nullable = false, length = 16)
    private MerchantStatus status = MerchantStatus.APPROVED;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "approved_by")
    private Long approvedBy;

    public Merchant(String name) { this.name = name; }

    /** 사장님 신청으로 만든 가게. 운영자가 승인하기 전에는 PENDING */
    public static Merchant applied(String name, String address, String phone, String kakaoPlaceId, String kakaoPlaceUrl) {
        Merchant m = new Merchant(name);
        m.address = address;
        m.phone = phone;
        m.kakaoPlaceId = kakaoPlaceId;
        m.kakaoPlaceUrl = kakaoPlaceUrl;
        m.status = MerchantStatus.PENDING;
        return m;
    }

    /**
     * 거절된 가게로 다시 신청한다. 가게 줄은 그대로 두고 적은 값만 바꿔 확인 중으로 돌린다.
     * 신청 기록은 신청마다 한 줄씩 남으므로(owner_application) 거절 이유는 지워지지 않는다(FX-17).
     */
    public void reapply(String name, String address, String phone, String kakaoPlaceId, String kakaoPlaceUrl) {
        if (!canReapply()) throw new IllegalStateException("거절된 가게만 다시 신청할 수 있다: " + status);
        changeInfo(name, address, phone, kakaoPlaceId, kakaoPlaceUrl);
        this.status = MerchantStatus.PENDING;
    }

    /** 거절됐고 한 번도 승인된 적 없는 가게. 승인 뒤 정지·탈퇴된 가게는 다시 쓰지 않는다 */
    public boolean canReapply() { return status == MerchantStatus.REJECTED && approvedAt == null; }

    public boolean isApproved() { return status == MerchantStatus.APPROVED; }

    public void approve(Long adminId, LocalDateTime now) {
        this.status = MerchantStatus.APPROVED;
        this.approvedAt = now;
        this.approvedBy = adminId;
    }

    public void reject() { this.status = MerchantStatus.REJECTED; }

    public void suspend() { this.status = MerchantStatus.SUSPENDED; }

    /** 정지를 푼다. 정지는 승인된 가게에만 하므로 승인 상태로 돌린다 */
    public void activate() { if (status == MerchantStatus.SUSPENDED) this.status = MerchantStatus.APPROVED; }

    public void changeInfo(String name, String address, String phone, String kakaoPlaceId, String kakaoPlaceUrl) {
        this.name = name;
        this.address = address;
        this.phone = phone;
        this.kakaoPlaceId = kakaoPlaceId;
        this.kakaoPlaceUrl = kakaoPlaceUrl;
    }
}
