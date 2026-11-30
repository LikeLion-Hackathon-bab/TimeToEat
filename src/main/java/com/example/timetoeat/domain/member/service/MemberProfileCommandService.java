package com.example.timetoeat.domain.member.service;


import com.example.timetoeat.domain.member.dto.request.UpdateProfileRequest;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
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
    private final MemberPreferenceProfileRepository preferenceProfileRepository;
    private final ImageUrlPolicy imageUrlPolicy;

    /**
     * 내 정보 수정 화면 저장. 화면이 읽은 버전(version, preferenceRevision)을 보내면 서버 값과 비교해
     * 다르면 저장하지 않고 409로 돌려준다(다른 기기가 먼저 저장함). 회원 행을 잠그고 비교하므로
     * 같은 버전으로 동시에 두 번 저장해도 하나만 통과한다. 버전을 안 보내면 지금처럼 저장한다.
     */
    public void updateProfile(Long meId, UpdateProfileRequest request) {
        MemberEntity me = lockActive(meId);
        if (request.getVersion() != null && request.getVersion() != me.getProfileVersion()) {
            throw new CustomException(MemberErrorCode.PROFILE_VERSION_CONFLICT);
        }
        if (request.getPreferenceRevision() != null && request.getPreferenceRevision() != preferenceRevisionOf(meId)) {
            throw new CustomException(MemberErrorCode.PROFILE_VERSION_CONFLICT);
        }
        updateProfile(me, request.getUserName(), request.getProfileImageUrl(), request.getBio());
    }

    // 잠금을 기다리는 사이 탈퇴가 끝났으면 저장하지 않는다(지운 개인정보를 다시 쓰지 않게).
    private MemberEntity lockActive(Long meId) {
        MemberEntity me = memberJpaRepository.findByIdForUpdate(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
        if (!me.isActive()) throw new CustomException(
                me.getStatus() == com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED
                        ? MemberErrorCode.MEMBER_SUSPENDED : MemberErrorCode.MEMBER_WITHDRAWN);
        return me;
    }

    private long preferenceRevisionOf(Long meId) {
        return preferenceProfileRepository.findById(meId).map(MemberPreferenceProfile::getRevision).orElse(0L);
    }

    // "" -> null
    private String norm(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    // 2) 필드 버전: 유효성/trim 가드 한 곳에서 처리
    // 가입(온보딩)에서 부른다. 버전 확인은 없지만 같은 잠금을 잡아, 버전을 확인하는 저장과 겹쳐도 한쪽씩 처리한다.
    public void updateProfile(Long meId, String userName, String profileImageUrl, String bio) {
        MemberEntity me = lockActive(meId);
        updateProfile(me, userName, profileImageUrl, bio);
    }

    private void updateProfile(MemberEntity me, String userName, String profileImageUrl, String bio) {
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
