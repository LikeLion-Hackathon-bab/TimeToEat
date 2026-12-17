package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.friend.service.FriendUnlinkService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.referral.dto.response.ReferralCreateResponse;
import com.example.timetoeat.domain.referral.entity.ReferralCode;
import com.example.timetoeat.domain.referral.exception.ReferralErrorCode;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Transactional
public class ReferralCommandService {

    private final ReferralCodeRepository referralRepo;
    private final MemberJpaRepository memberRepo;
    private final FriendUnlinkService friendUnlinkService;
    private final com.example.timetoeat.domain.block.service.BlockQueryService blockQuery;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final ReferralIdentityGuard identities;
    private final Clock clock;

    // 추천 링크 주소. 만료된 babmuckdang.site 기본값을 없앴다(재등록되면 공유 링크가 남의 사이트로 간다).
    // 우선순위: app.referral.base-url → CLIENT_BASE_URL + /invite → CLIENT_LOGIN_REDIRECT 의 origin + /invite → 상대 경로 /invite
    @Value("${app.referral.base-url:}")
    private String configuredBaseUrl;

    @Value("${CLIENT_BASE_URL:}")
    private String clientBaseUrl;

    @Value("${CLIENT_LOGIN_REDIRECT:}")
    private String clientLoginRedirect;

    static String resolveBaseUrl(String configured, String clientBase, String loginRedirect) {
        if (configured != null && !configured.isBlank()) return configured.trim().replaceFirst("/+$", "");
        if (clientBase != null && !clientBase.isBlank()) return clientBase.trim().replaceFirst("/+$", "") + "/invite";
        if (loginRedirect != null && !loginRedirect.isBlank()) {
            try {
                var u = java.net.URI.create(loginRedirect.trim());
                if (u.getScheme() != null && u.getRawAuthority() != null)
                    return u.getScheme() + "://" + u.getRawAuthority() + "/invite";
            } catch (IllegalArgumentException ignore) { /* 아래 상대 경로 */ }
        }
        return "/invite";
    }

    @Value("${app.referral.ttl-days:7}")
    private int ttlDays;

    // 가입하고 이 기간 안에 등록한 초대만 보상한다(기존 회원끼리 보상만 노린 등록 막기)
    @Value("${app.referral.redeem-window-days:7}")
    private int redeemWindowDays = 7;

    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RND = new SecureRandom();

    private String newCode() {
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            StringBuilder sb = new StringBuilder(10);
            for (int i = 0; i < 10; i++) sb.append(ALPHABET[RND.nextInt(ALPHABET.length)]);
            String code = sb.toString();
            if (!referralRepo.existsByCode(code)) return code;
        }
        throw codeUnavailable();
    }

    /** 코드 만들기를 몇 번까지 해 볼지. 32^10 칸이라 실제로는 한 번에 된다. 끝없이 돌지 않게 상한을 둔다. */
    static final int MAX_CODE_ATTEMPTS = 5;

    private static CustomException codeUnavailable() {
        return new CustomException(com.example.timetoeat.global.error.GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "초대 코드를 만들지 못했습니다. 잠시 뒤에 다시 시도해 주세요.");
    }

    // 추천 코드 생성
    public ReferralCreateResponse create(Long meId) {
        MemberEntity me = memberRepo.findById(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now(clock);
        // 코드 충돌이 아닌 제약 위반(예: 지운 회원)에도 끝없이 돌던 while(true) 를 상한 있는 반복으로 바꾼다
        DataIntegrityViolationException last = null;
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            String code = newCode();
            try {
                ReferralCode saved = referralRepo.save(
                        ReferralCode.builder()
                                .inviter(me)
                                .code(code)
                                .expiresAt(now.plusDays(ttlDays))
                                .build()
                );
                String link = resolveBaseUrl(configuredBaseUrl, clientBaseUrl, clientLoginRedirect) + "?code=" + saved.getCode();
                return ReferralCreateResponse.of(saved.getCode(), link, saved.getExpiresAt());
            } catch (DataIntegrityViolationException dup) {
                // 같은 시각에 같은 코드가 생성된 케이스 → 재시도
                last = dup;
            }
        }
        throw last;
    }

    // 추천 코드 수령(가입 완료 후 로그인 상태에서 호출)
    public void redeem(Long meId, String code) {
        String key = code == null ? null : code.trim().toUpperCase();
        var entity = referralRepo.findForUpdateByCode(key)
                .orElseThrow(() -> new CustomException(ReferralErrorCode.CODE_NOT_FOUND));

        // 차단·친구 끊기와 같은 순서(작은 id부터)로 두 회원 행을 잠근 뒤에 읽는다.
        // 잠금 전에 일반 SELECT를 하면 그 시점 스냅숏으로 아래 차단·끊기 검사를 해서, 동시에 들어온 차단을 놓친다.
        Long inviterId = entity.getInviter().getId();
        if (meId != null && !inviterId.equals(meId))
            memberRepo.lockPairInIdOrder(Math.min(inviterId, meId), Math.max(inviterId, meId));
        MemberEntity me = memberRepo.findById(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now(clock);

        if (entity.isExpired(now)) throw new CustomException(ReferralErrorCode.CODE_EXPIRED);
        if (entity.isUsed()) throw new CustomException(ReferralErrorCode.CODE_ALREADY_USED);
        if (entity.getInviter().getId().equals(me.getId()))
            throw new CustomException(ReferralErrorCode.SELF_REFERRAL_NOT_ALLOWED);

        // 회원당 1회: 다른 추천인의 코드를 또 등록해 추천 보상을 반복 수령하지 못하게
        if (referralRepo.existsByUsedBy_Id(me.getId()))
            throw new CustomException(ReferralErrorCode.ALREADY_REDEEMED);

        // 친구를 끊은 쌍: 끊긴 쪽이 끊기 전 코드로 혼자 되돌리는 등록은 코드·등록 기회·쿠폰을 쓰기 전에 거절한다
        if (!friendUnlinkService.mayRelinkOnRedeem(entity.getInviter().getId(), me.getId(), entity.getCreatedAt()))
            throw new CustomException(ReferralErrorCode.UNLINKED_PAIR);
        // 차단 중인 쌍도 같은 이유로 거절한다. 차단 사실을 드러내지 않게 같은 오류를 쓴다.
        if (blockQuery.isBlockedEitherWay(entity.getInviter().getId(), me.getId()))
            throw new CustomException(ReferralErrorCode.UNLINKED_PAIR);

        // 친구 맺기(코드 등록)는 그대로 두고, 보상만 노린 경우는 보상 대상에서 뺀다(#354)
        //  - 가입하고 7일이 지난 회원: 오래된 회원끼리 코드를 주고받아 쿠폰만 받지 못하게
        //  - 상대가 이미 내 코드로 가입한 경우(서로 등록)
        //  - 같은 카카오 계정으로 이미 초대 코드를 등록한 적이 있는 경우(탈퇴 뒤 재가입)
        // 코드 행을 바꾸기 전에 판단한다(바꾼 뒤 조회하면 자동 flush 로 유일 키 충돌이 아래 catch 밖에서 난다)
        boolean eligible = isNewMember(me, now)
                && !referralRepo.existsByInviter_IdAndUsedBy_Id(me.getId(), entity.getInviter().getId())
                && identities.claim(me.getId(), now);
        entity.markUsed(me, now);
        if (!eligible) entity.markIneligible();
        try {
            // 서로 다른 코드로 동시에 들어온 두 요청은 위 검사를 함께 통과할 수 있다 → uk_referral_code_used_by 가 막는다.
            // 쿠폰 발급 전에 flush 해 충돌을 여기서 받는다.
            referralRepo.saveAndFlush(entity);
        } catch (DataIntegrityViolationException dup) {
            throw new CustomException(ReferralErrorCode.ALREADY_REDEEMED);
        }
        // 전에 서로 친구를 끊었던 쌍이면 다시 친구가 된다(등록 전에 허용되는지 확인함)
        friendUnlinkService.relink(entity.getInviter().getId(), me.getId());
        // 쿠폰은 여기서 주지 않는다. 가입한 사람이 첫 식사 인증을 하면 ReferralRewardService 가 두 사람에게 준다(#354)
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.ReferralRedeemed( // F25: 커밋 뒤 추천인 알림
                entity.getId(), entity.getInviter().getId(), me.getId(), eligible));
    }

    private boolean isNewMember(MemberEntity me, LocalDateTime now) {
        return me.getCreatedAt() == null || !me.getCreatedAt().plusDays(redeemWindowDays).isBefore(now);
    }
}
