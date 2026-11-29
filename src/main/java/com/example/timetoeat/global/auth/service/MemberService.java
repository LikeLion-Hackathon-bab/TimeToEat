package com.example.timetoeat.global.auth.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.SocialAccount;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.model.provider.KakaoUser;
import com.example.timetoeat.global.auth.model.provider.Oauth2Provider;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.repository.SocialAccountRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Service
public class MemberService {
    private final MemberJpaRepository memberJpaRepository;
    private final SocialAccountRepository socialAccountRepository;

    @Transactional
    public SocialAccount findByProviderId(Oauth2Provider oauth2Provider) {
        return socialAccountRepository.findByProviderId(oauth2Provider.getProviderId())
                .orElseGet(() -> registerByOAuth2(oauth2Provider));
    }

    @Transactional
    public SocialAccount registerByOAuth2(Oauth2Provider oauth2Provider) {
        Role role = GenerateRole();
        MemberEntity memberEntity = MemberEntity.from(oauth2Provider, role);
        memberJpaRepository.save(memberEntity);
        SocialAccount socialAccount = SocialAccount.from(oauth2Provider, memberEntity);
        return socialAccountRepository.save(socialAccount);
    }

    /**
     * 이미 가입한 회원이 다시 로그인할 때 카카오 사진을 반영한다.
     * 사진이 비어 있거나(예전 온보딩이 지운 경우 포함) 예전 카카오 사진이면 새 주소로 바꾼다.
     */
    @Transactional
    public void refreshProviderImage(SocialAccount socialAccount, Oauth2Provider oauth2Provider) {
        String fresh = oauth2Provider.getProfileUrl();
        if (fresh == null) return;
        // 내 정보 저장(MemberProfileCommandService)과 같은 행 잠금. 둘이 겹쳐도 한쪽 쓰기가 다른 쪽을 덮지 않는다.
        memberJpaRepository.findByIdForUpdate(socialAccount.getMemberEntity().getId())
                .ifPresent(m -> m.refreshProviderImage(fresh, KakaoUser.isKakaoImage(m.getProfileImageUrl())));
    }

    private Role GenerateRole() {
        return Role.ROLE_MEMBER;
    }

    public MemberEntity getById(Long memberId) {
        return memberJpaRepository.findById(memberId)
                .orElseThrow(() -> new EntityNotFoundException("회원을 찾을 수 없습니다. ID: " + memberId));
    }
}
