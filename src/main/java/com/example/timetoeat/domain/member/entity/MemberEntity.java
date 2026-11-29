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

    public static MemberEntity from(Oauth2Provider oauth2Provider, Role role) {
        return MemberEntity.builder()
                .username(oauth2Provider.getUsername())
                .email(oauth2Provider.getEmail())
                .profileImageUrl(oauth2Provider.getProfileUrl())
                .role(role)
                .build();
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
}
