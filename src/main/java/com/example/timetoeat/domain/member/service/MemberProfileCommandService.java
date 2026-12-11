package com.example.timetoeat.domain.member.service;


import com.example.timetoeat.domain.member.dto.request.UpdateProfileRequest;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.image.ImageUrlPolicy;
import com.example.timetoeat.global.image.UploadPaths;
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
        // 닉네임은 알림·채팅·목록에 그대로 붙는다. 줄바꿈·방향 바꾸기·0폭 문자, 보이는 글자가 없는 이름은 받지 않는다
        // 지금 저장된 이름을 그대로 보낸 것은 검사하지 않는다. 규칙 전에 저장된 이름이어도 소개·사진만 바꾸는 저장이 막히지 않게
        String u = userName == null ? null
                : userName.trim().equals(me.getUsername()) ? me.getUsername()
                : com.example.timetoeat.global.text.DisplayText.name(userName)
                        .orElseThrow(() -> new CustomException(MemberErrorCode.INVALID_USERNAME));
        // 새 프로필 사진 주소는 업로드 CDN(허용 호스트) https 이고 내가 올린 프로필 경로(profiles/{내 번호}/...)만.
        // 남의 프로필·글 사진 주소로 다른 회원인 척하지 못하게 한다.
        // 지금 값(카카오 기본 사진, 예전 주소 등)을 그대로 다시 보내거나 비우는 것은 허용. 카카오 사진은 로그인 때 서버가 직접 바꾼다.
        String image = norm(profileImageUrl);
        if (image != null && !image.equals(me.getProfileImageUrl()) && !isMyProfileUpload(image, me.getId())) {
            throw new CustomException(MemberErrorCode.INVALID_PROFILE_IMAGE_URL);
        }
        me.updateProfile(
                u,
                image,
                norm(com.example.timetoeat.global.text.DisplayText.bio(bio))
        );
    }

    private boolean isMyProfileUpload(String url, Long meId) {
        java.net.URI uri = imageUrlPolicy.parseAllowed(url);
        if (uri == null || !UploadPaths.isCanonicalPath(uri)) return false;
        UploadPaths.Owner owner = UploadPaths.ownerOf(uri);
        return owner != null && owner.is(UploadPaths.Kind.PROFILES, meId);
    }
}
