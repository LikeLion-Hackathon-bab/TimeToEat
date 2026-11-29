package com.example.timetoeat.domain.invitation.adap.out.persistence;

import com.example.timetoeat.domain.invitation.adap.in.data.InvitationListData;
import com.example.timetoeat.domain.invitation.adap.out.mapper.InvitationMapper;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitationList;
import com.example.timetoeat.domain.invitation.application.port.out.SaveInvitation;
import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class InvitationAdap implements LoadInvitation, SaveInvitation, LoadInvitationList {

    private final InvitationRepository invitationRepository;
    private final MemberJpaRepository memberJpaRepository;
    private final InvitationMapper mapper;
    private final java.time.Clock clock;

    @Override
    public Invitation save(Invitation invitation) {
        if (invitation.invitationId() == null) {
            MemberEntity inviter = memberJpaRepository.findById(invitation.inviterId().getId())
                    .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.UNAUTHORIZED, "보내는 회원을 찾을 수 없습니다."));
            MemberEntity invitee = memberJpaRepository.findById(invitation.inviteeId().getId())
                    .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.NOT_FOUND, "초대할 회원을 찾을 수 없습니다."));
            InvitationEntity invitationEntity = mapper.toEntity(invitation, inviter, invitee);
            try {
                InvitationEntity saved = invitationRepository.saveAndFlush(invitationEntity);
                return mapper.toDomain(saved);
            } catch (org.springframework.dao.DataIntegrityViolationException dup) {
                // uk_invitation_pending_pair(db/invitation_pending_unique.sql): 같은 보낸이→받는이 PENDING 이 이미 있다.
                throw new com.example.timetoeat.global.error.exception.CustomException(
                        com.example.timetoeat.domain.invitation.exception.InvitationErrorCode.ALREADY_PENDING);
            }
        }
        java.time.LocalDateTime now = java.time.LocalDateTime.now(clock);
        if (invitationRepository.resolvePending(invitation.invitationId().id(), invitation.status(), now) != 1) {
            // 마감 시각에 딱 걸린 경우(서비스 확인 뒤 마감이 지남)도 마감으로 알린다.
            boolean expired = invitationRepository.findById(invitation.invitationId().id())
                    .map(e -> e.getStatus() == com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING
                            && e.getExpiresAt() != null && !now.isBefore(e.getExpiresAt()))
                    .orElse(false);
            if (expired) throw new com.example.timetoeat.global.error.exception.CustomException(
                    com.example.timetoeat.domain.invitation.exception.InvitationErrorCode.EXPIRED);
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "이미 처리된 초대입니다.");
        }
        return invitation;
    }

    @Override
    public Optional<Invitation> findForUpdate(InvitationId invitationId) {
        return invitationRepository.findForUpdate(invitationId.id()).map(mapper::toDomain);
    }

    @Override
    public boolean cancelPending(InvitationId invitationId, MemberId inviterId, java.time.LocalDateTime now) {
        return invitationRepository.cancelPending(invitationId.id(), inviterId.getId(), now) == 1;
    }

    @Override
    public int expireDuePair(MemberId inviterId, MemberId inviteeId, java.time.LocalDateTime now) {
        return invitationRepository.expireDuePair(inviterId.getId(), inviteeId.getId(), now);
    }

    @Override
    public void lockPair(MemberId first, MemberId second) {
        long a = first.getId(), b = second.getId();
        invitationRepository.lockMembersInIdOrder(Math.min(a, b), Math.max(a, b));
    }

    @Override
    public long countSentSince(MemberId inviterId, MemberId inviteeId, java.time.LocalDateTime since) {
        return invitationRepository.countSentSince(inviterId.getId(), inviteeId.getId(), since);
    }

    @Override
    public boolean existsPending(MemberId inviterId, MemberId inviteeId) {
        return invitationRepository.existsPending(inviterId.getId(), inviteeId.getId());
    }

    @Override
    public Optional<Invitation> findById(InvitationId invitationId) {
        return invitationRepository.findById(invitationId.id())
                .map(mapper::toDomain);
    }


    @Override
    public List<InvitationListData> findInvitationListById(MemberId inviteeId, java.time.LocalDateTime now) {
        List<InvitationEntity> inviters = invitationRepository.findInviterByInvitee(inviteeId.getId(), now);
        return inviters.stream()
                .map(mapper::toInvitationListData)
                .collect(Collectors.toList());
    }

    @Override
    public List<com.example.timetoeat.domain.invitation.adap.in.data.SentInvitationData> findSent(
            MemberId inviterId, java.time.LocalDateTime since, int limit) {
        return invitationRepository.findSentByInviter(inviterId.getId(), since,
                        org.springframework.data.domain.PageRequest.of(0, limit))
                .stream().map(mapper::toSentData).toList();
    }

    @Override
    public Optional<com.example.timetoeat.domain.invitation.adap.in.data.InvitationDetailData> findDetail(InvitationId invitationId) {
        return invitationRepository.findWithMembers(invitationId.id()).map(mapper::toDetailData);
    }

    @Override
    public List<Long> getAcceptedRoomIds(MemberId viewer) {
        return invitationRepository.findAcceptedRoomIds(viewer.getId());
    }
}
