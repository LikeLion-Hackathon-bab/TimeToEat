package com.example.timetoeat.domain.member.service;


import com.example.timetoeat.domain.member.dto.request.UpdateProfileRequest;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.image.ImageUrlPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class MemberProfileCommandService {

    private final MemberJpaRepository memberJpaRepository;
    private final ImageUrlPolicy imageUrlPolicy;

    // 1) DTO 버전: 공통 필드 버전으로 위임 (검증/trim 일원화)
    public void updateProfile(Long meId, UpdateProfileRequest request) {
        updateProfile(meId, request.getUserName(), request.getProfileImageUrl(), request.getBio());
    }

    // "" -> null
    private String norm(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    // 2) 필드 버전: 유효성/trim 가드 한 곳에서 처리
    public void updateProfile(Long meId, String userName, String profileImageUrl, String bio) {
        MemberEntity me = memberJpaRepository.findById(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        String u = userName == null ? null : userName.trim();
        if (u != null && u.isEmpty()) {
            throw new CustomException(MemberErrorCode.INVALID_USERNAME);
        }
        // 새 프로필 사진 주소는 업로드 CDN(허용 호스트) https 만. 지금 값(카카오 기본 사진 등)을 그대로 다시 보내거나 비우는 것은 허용.
        String image = norm(profileImageUrl);
        if (image != null && !image.equals(me.getProfileImageUrl()) && !imageUrlPolicy.isAllowed(image)) {
            throw new CustomException(MemberErrorCode.INVALID_PROFILE_IMAGE_URL);
        }
        me.updateProfile(
                u,
                image,
                norm(bio)
        );
    }
}
