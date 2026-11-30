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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@RequiredArgsConstructor
@Service
public class MemberService {
    private final MemberJpaRepository memberJpaRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final PlatformTransactionManager transactionManager;

    /** 로그인한 소셜 계정과 이번 요청에서 새로 만들었는지. */
    public record LoginAccount(SocialAccount account, boolean created) {}

    /**
     * 소셜 계정으로 회원을 찾고, 없으면 만든다.
     * 같은 계정의 첫 로그인이 겹치면 늦은 쪽은 member.email 유일 키 충돌을 맞는다(#401). 그때는 먼저 만든 회원으로 로그인한다.
     * 생성은 자기 트랜잭션에서 끝내고, 다시 읽기는 그 밖에서 한다.
     * 바깥 트랜잭션 안에서 충돌을 잡으면 rollback-only 로 커밋 때 500 이 나고, 반복 읽기 스냅샷 때문에 다시 읽어도 안 보인다.
     * 그래서 트랜잭션 밖에서만 부른다. NOT_SUPPORTED 로 감싸면 첫 조회의 연결을 끝까지 쥔 채 생성용 연결을 하나 더 잡아
     * 동시 로그인이 몰릴 때 연결 풀이 바닥났다.
     */
    public LoginAccount findOrRegister(Oauth2Provider oauth2Provider) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("findOrRegister 는 트랜잭션 밖에서 불러야 합니다.");
        }
        String providerId = oauth2Provider.getProviderId();
        var found = socialAccountRepository.findByProviderId(providerId);
        if (found.isPresent()) return new LoginAccount(found.get(), false);
        try {
            return new LoginAccount(requiresNew().execute(status -> registerByOAuth2(oauth2Provider)), true);
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException race) {
            // 교착(1213)으로 끝나는 경우도 있다. 먼저 커밋한 쪽의 행이 있으면 그 회원으로 로그인한다.
            return socialAccountRepository.findByProviderId(providerId)
                    .map(account -> new LoginAccount(account, false))
                    .orElseThrow(() -> race);
        }
    }

    private TransactionTemplate requiresNew() {
        var template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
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
