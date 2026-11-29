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
        return true;
    }

    // 프로필 변경
    public void updateProfile(String username, String profileImageUrl, String bio) {

        if (username != null && !username.isBlank()) {
            this.username = username;
        }

        this.profileImageUrl = profileImageUrl;  // null 허용
        this.bio = bio;  // null 허용
    }
}
