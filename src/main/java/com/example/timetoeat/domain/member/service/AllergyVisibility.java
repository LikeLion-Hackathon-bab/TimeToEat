package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알레르기(건강 정보)를 누가 볼 수 있는지.
 * 본인, 친구({@link FriendDirectory}), 같은 초대(대기·수락)·같은 그룹 초대나 같은 공고에 있는 상대만 본다.
 * 그 밖의 로그인 회원에게는 알레르기 목록을 비워서 준다. 좋아요·싫어요는 그대로 공개.
 * 알레르기 정보 수집·이용에 지금 버전으로 동의하지 않은 회원의 알레르기는 본인 말고 아무도 못 본다(#326).
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AllergyVisibility {

    private final FriendDirectory friendDirectory;
    private final InvitationRepository invitationRepository;
    private final ParticipationRepository participationRepository;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;
    private final AgreementQueryService agreementQueryService;

    public boolean canSee(Long viewerId, Long memberId) {
        if (viewerId == null || memberId == null) return false;
        if (viewerId.equals(memberId)) return true;
        if (!agreementQueryService.isAgreed(memberId, TermsType.ALLERGY)) return false;
        if (friendDirectory.friendIdsOf(viewerId).contains(memberId)) return true;
        if (invitationRepository.existsActiveBetween(viewerId, memberId)) return true;
        if (groups.sameActiveGroup(viewerId, memberId)) return true; // 같은 그룹 초대(#399)의 다른 친구
        return participationRepository.sharesPost(viewerId, memberId);
    }
}
