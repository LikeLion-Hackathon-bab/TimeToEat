package com.example.timetoeat.domain.inquiry.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Objects;

/** 고객 문의(#358). 답변은 관리자 API(#826)가 채운다. 열 형식은 db/inquiry.sql 과 같다. */
@Getter
@Entity
@Table(
        name = "inquiry",
        uniqueConstraints = @UniqueConstraint(name = "uk_inquiry_member_idempotency_key",
                columnNames = {"member_id", "idempotency_key"}),
        indexes = @Index(name = "idx_inquiry_member_created_at", columnList = "member_id, created_at")
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Inquiry extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 탈퇴로 회원 행이 지워지면 문의도 같이 지운다
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private MemberEntity member;

    // 값 추가 때 ALTER 가 필요 없게 VARCHAR
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private InquiryCategory category;

    @Column(nullable = false, length = 60)
    private String title;

    @Column(nullable = false, length = 2000)
    private String content;

    @Column(name = "reply_email", length = 254)
    private String replyEmail;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private InquiryStatus status;

    @Column(columnDefinition = "TEXT")
    private String answer;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Builder
    private Inquiry(MemberEntity member, InquiryCategory category, String title, String content,
                    String replyEmail, String appVersion, String idempotencyKey) {
        this.member = Objects.requireNonNull(member, "member must not be null");
        this.category = Objects.requireNonNull(category, "category must not be null");
        this.title = Objects.requireNonNull(title, "title must not be null");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.replyEmail = replyEmail;
        this.appVersion = appVersion;
        this.idempotencyKey = idempotencyKey;
        this.status = InquiryStatus.RECEIVED;
    }

    /** 답변 최대 글자 수(코드 포인트). 열은 TEXT 지만 화면에서 읽을 만한 길이로 막는다. */
    public static final int ANSWER_MAX = 2000;

    /**
     * 답변을 적는다(#826). 처음이면 답변 시각을 남기고 true. 이미 답한 문의면 글만 고치고 답변 시각은 그대로 둔다(false).
     * 글 검사(빈 값·길이)는 서비스가 한다.
     */
    public boolean answer(String text, LocalDateTime now) {
        this.answer = Objects.requireNonNull(text, "answer must not be null");
        if (status == InquiryStatus.ANSWERED) return false;
        this.status = InquiryStatus.ANSWERED;
        this.answeredAt = Objects.requireNonNull(now, "now must not be null");
        return true;
    }
}
