package com.example.timetoeat.domain.member.entity;

import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.model.provider.Oauth2Provider;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
// 바뀐 열만 UPDATE 한다. 탈퇴 직전에 회원을 읽어 둔 다른 요청이 저장하며 상태·이름을 되돌리지 않게 한다.
@org.hibernate.annotations.DynamicUpdate
@Table(name = "member")
@Entity
public class MemberEntity extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "username", nullable = false, length = 50)
    private String username;

    @Column(name = "email", nullable = false, length = 255, unique = true)
    private String email;

    @Column(name = "profile_image_url", length = 512)
    private String profileImageUrl;

    // 자기 소개
    @Column(name = "bio", length = 150)
    private String bio;

    private int age;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private Role role;

    // 모든 기기 로그아웃 때마다 1 오른다. access 토큰의 sv 가 이보다 작으면 막는다(SessionVersionGuard).
    // 기존 행은 db/member_session_version.sql 이 0 으로 채운다.
    // updatable = false: 회원을 저장할 때 이 칸은 쓰지 않는다. 미리 읽어 둔 회원을 저장해도 올린 번호가 0 으로 돌아가지 않게.
    // 올리는 길은 MemberJpaRepository.increaseSessionVersion 하나뿐이다.
    @Builder.Default
    @Column(name = "session_version", nullable = false, updatable = false)
    private int sessionVersion = 0;

    // 선호 메뉴 (예: "한식, 중식, 샐러드", json, enum 등 선택 가능)
    @Column(nullable = true, length = 100)
    private String preferredMenus;

    // 비선호 메뉴 (동일 방식)
    @Column(nullable = true, length = 100)
    private String dislikedMenus;

    // 지금까지의 밥 약속 참여 횟수
    @Column(nullable = false)
    private int meetingCount;

    /**
     * 내 정보(이름·소개·사진) 버전. 바뀌어 저장될 때마다 +1. 기존 회원은 0. db/member_profile_version.sql
     * 두 기기에서 고칠 때 화면이 읽은 번호와 다르면 저장하지 않는다(MemberProfileCommandService).
     */
    @Column(name = "profile_version", nullable = false)
    private long profileVersion;

    // 회원 상태. 기존 행은 db/member_status.sql 이 ACTIVE 로 채운다.
    // ENUM 열은 값 추가 때마다 ALTER가 필요해 VARCHAR로 둔다(article.upload_method 와 같음).
    @Builder.Default
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private MemberStatus status = MemberStatus.ACTIVE;

    @Column(name = "status_changed_at")
    private java.time.LocalDateTime statusChangedAt;

    public static MemberEntity from(Oauth2Provider oauth2Provider, Role role) {
        return MemberEntity.builder()
                .username(oauth2Provider.getUsername())
                .email(oauth2Provider.getEmail())
                .profileImageUrl(oauth2Provider.getProfileUrl())
                .role(role)
                .build();
    }

    /**
     * 로그인 때 받은 카카오 사진으로 비어 있는 사진이나 예전 카카오 사진을 바꾼다.
     * 회원이 직접 올린 사진(카카오 주소가 아님)은 그대로 둔다. 바뀌었으면 true.
     */
    public boolean refreshProviderImage(String providerImageUrl, boolean currentIsProviderImage) {
        if (providerImageUrl == null || providerImageUrl.equals(this.profileImageUrl)) return false;
        if (this.profileImageUrl != null && !this.profileImageUrl.isBlank() && !currentIsProviderImage) return false;
        this.profileImageUrl = providerImageUrl;
        this.profileVersion++; // 열어 둔 수정 화면이 예전 사진으로 되돌리지 않게
        return true;
    }

    // 프로필 변경. 실제로 바뀐 값이 있을 때만 버전을 올린다(같은 내용을 다시 보내도 충돌이 나지 않게).
    public void updateProfile(String username, String profileImageUrl, String bio) {
        String nextName = (username != null && !username.isBlank()) ? username : this.username;
        boolean changed = !java.util.Objects.equals(this.username, nextName)
                || !java.util.Objects.equals(this.profileImageUrl, profileImageUrl)
                || !java.util.Objects.equals(this.bio, bio);

        this.username = nextName;
        this.profileImageUrl = profileImageUrl;  // null 허용
        this.bio = bio;  // null 허용
        if (changed) this.profileVersion++;
    }

    public boolean isActive() {
        return status == null || status == MemberStatus.ACTIVE;
    }

    /** 상태를 바꾼다. 탈퇴한 회원은 다른 상태로 되돌리지 않는다. */
    public void changeStatus(MemberStatus next, java.time.LocalDateTime at) {
        if (next == null || next == this.status) return;
        if (this.status == MemberStatus.WITHDRAWN) {
            throw new IllegalStateException("탈퇴한 회원의 상태는 바꿀 수 없습니다.");
        }
        this.status = next;
        this.statusChangedAt = at;
    }

    /** 탈퇴한 회원의 화면 이름. 남의 글에 남은 댓글·확정된 약속의 참여자 칸에 이 이름이 보인다. */
    public static final String WITHDRAWN_NAME = "탈퇴한 회원";

    /**
     * 탈퇴: 개인정보를 지우고 상태를 WITHDRAWN 으로 바꾼다. 행은 남긴다(댓글·약속 기록의 외래키).
     * email 은 유일 키라 회원 번호로 만든 가짜 주소(.invalid, RFC 2606)로 바꾼다.
     */
    public void withdraw(java.time.LocalDateTime at) {
        changeStatus(MemberStatus.WITHDRAWN, at);
        this.username = WITHDRAWN_NAME;
        this.email = "withdrawn-" + id + "@deleted.invalid";
        this.profileImageUrl = null;
        this.bio = null;
        this.age = 0;
        this.preferredMenus = null;
        this.dislikedMenus = null;
        this.profileVersion++;
    }
}
