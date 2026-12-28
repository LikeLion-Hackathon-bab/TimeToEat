package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.notification.event.NotificationEvents.SeatOpened;
import com.example.timetoeat.domain.plans.meeting.RoomLeaveService;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * 탈퇴 뒤 다른 회원과 얽힌 활동을 정리한다. 탈퇴 커밋 뒤에 돌고, 실패하면 {@link WithdrawalSweeper} 가 다시 부른다.
 * 모든 단계는 여러 번 돌아도 결과가 같다(이미 정리된 행은 건너뜀).
 *
 * - 내가 연 모집 중(OPEN) 공고: 잠근 뒤 마감(MANUAL)하고 참여 행을 지운다. 대기실은 만들지 않는다(마감 이벤트를 내지 않음).
 *   참여자에게 알리는 일은 공고 취소 기능(알림 종류 추가)이 들어오면 그쪽으로 바꾼다.
 * - 내가 연 마감 공고 대기실(확정 전): 참여 행을 지우고 소켓 방을 해산한다. 남은 사람이 나가도 다시 모집하지 않는다.
 * - 내가 참여한 모집 중 공고: 참여 행을 지우고 빈자리 사건을 낸다(아직 방이 없다, #822).
 * - 내가 참여한 대기실(마감됐지만 확정 전 공고): 일반 나가기와 같게 처리한다(혼자 남으면 다시 모집, 소켓 방 정리).
 * - 대기 중(PENDING) 초대: 보낸 것·받은 것 모두 CANCELLED.
 * - 수락됐지만 확정 전 초대 방: 일반 나가기와 같게 CANCELLED + 소켓 방 정리.
 * - 그룹 초대(#399): 보낸 그룹은 취소·해산, 받은 그룹은 내 초대만 취소(남은 사람으로 확정·종료·해산). 결과 있는 그룹은 그대로.
 * - 확정된 약속은 여기서 건드리지 않는다. 참여자 칸에는 '탈퇴한 회원'으로 보인다(약속 취소·철회 기능이 들어오면 거기서 처리).
 */
@Slf4j
@Component
public class WithdrawalActivityCleanup {
    @PersistenceContext
    private EntityManager em;
    private final TransactionTemplate tx;
    private final RoomLeaveService rooms;
    private final MatchingPostService socket;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationService groups;
    private final ApplicationEventPublisher events;

    public WithdrawalActivityCleanup(org.springframework.transaction.PlatformTransactionManager txManager, RoomLeaveService rooms,
                                     MatchingPostService socket,
                                     com.example.timetoeat.domain.invitation.group.GroupInvitationService groups,
                                     ApplicationEventPublisher events) {
        // 탈퇴 커밋 뒤(AFTER_COMMIT)에도 부르므로 늘 새 트랜잭션으로 연다. 단계마다 따로 커밋해 한 단계 실패가 다른 단계를 되돌리지 않는다.
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.rooms = rooms;
        this.socket = socket;
        this.groups = groups;
        this.events = events;
    }

    /** @return 모든 단계가 오류 없이 끝났으면 true */
    public boolean run(Long memberId) {
        boolean ok = true;
        // 내 모집 중 공고: 한 트랜잭션에서 잠그고 먼저 닫은 뒤 참여 행을 지운다.
        // (닫기 전에 지우면 그 사이 새 참여가 들어와 탈퇴한 사람의 마감 공고에 남는다)
        ok &= step("내 모집 중 공고 마감", () -> tx.executeWithoutResult(s -> {
            List<?> open = em.createNativeQuery("SELECT id FROM post WHERE member_id = :id AND status = 'OPEN' FOR UPDATE")
                    .setParameter("id", memberId).getResultList();
            if (open.isEmpty()) return;
            em.createNativeQuery("UPDATE post SET status = 'CLOSED', close_reason = 'MANUAL' WHERE member_id = :id AND status = 'OPEN'")
                    .setParameter("id", memberId).executeUpdate();
            em.createNativeQuery("DELETE FROM participation WHERE post_id IN (:ids)")
                    .setParameter("ids", open).executeUpdate();
        }));
        // 내가 연 마감 공고 대기실(확정 전): 참여 행을 지우고 소켓 방을 해산한다.
        // 작성자는 참여 행이 없어 아래 '대기실 나가기'에 잡히지 않는다.
        for (Long postId : ids("SELECT p.id FROM post p WHERE p.member_id = :id AND p.status = 'CLOSED' "
                + "AND NOT EXISTS (SELECT 1 FROM confirmed_meeting c WHERE c.post_id = p.id)", memberId)) {
            ok &= step("내 대기실 해산 post=" + postId, () -> {
                int removed = tx.execute(s -> {
                    em.createNativeQuery("SELECT id FROM post WHERE id = :p FOR UPDATE").setParameter("p", postId).getResultList();
                    if (confirmedMeeting(postId)) return -1;
                    return em.createNativeQuery("DELETE FROM participation WHERE post_id = :p")
                            .setParameter("p", postId).executeUpdate();
                });
                if (removed > 0) socket.leaveAnnouncement(postId, memberId, true);
            });
        }
        // 비운 자리는 직접 나갈 때처럼 빈자리 사건을 낸다(#822). 보낼지는 알림 쪽이 커밋 뒤 공고를 다시 읽어 정한다
        ok &= step("모집 중 공고 참여 취소", () -> tx.executeWithoutResult(s -> {
            // 공고 행에 공유 잠금을 건 채 고른다. 참여로 공고를 마감하려면 배타 잠금이 필요해 이 트랜잭션이 끝날 때까지 기다린다.
            // 배타 잠금(FOR UPDATE)은 쓰지 않는다: 스캔한 지난 공고까지 잠가, 같은 공고를 공유 잠금으로 읽는 참여(시간 겹침 검사)와 교착이 난다
            List<Long> freed = longs(em.createNativeQuery("SELECT p.id FROM post p JOIN participation pa ON pa.post_id = p.id "
                    + "WHERE pa.member_id = :id AND p.status = 'OPEN' FOR SHARE OF p").setParameter("id", memberId).getResultList());
            if (freed.isEmpty()) return;
            em.createNativeQuery("DELETE FROM participation WHERE member_id = :id AND post_id IN (:ids)")
                    .setParameter("id", memberId).setParameter("ids", freed).executeUpdate();
            freed.forEach(postId -> events.publishEvent(new SeatOpened(postId)));
        }));
        for (Long postId : ids("SELECT pa.post_id FROM participation pa JOIN post p ON p.id = pa.post_id "
                + "WHERE pa.member_id = :id AND p.status = 'CLOSED' "
                + "AND NOT EXISTS (SELECT 1 FROM confirmed_meeting c WHERE c.post_id = p.id)", memberId)) {
            ok &= step("대기실 나가기 post=" + postId, () -> tx.executeWithoutResult(s -> rooms.leaveAnnouncement(memberId, postId)));
        }
        // 그룹 초대(#399)는 그룹 행을 잠그고 그룹 규칙대로 정리한다(해산·확정·Socket 방). 아래 1:1 정리에서는 뺀다.
        for (Long groupId : tx.execute(s -> groups.activeGroupsOf(memberId))) {
            ok &= step("그룹 초대 정리 group=" + groupId, () -> tx.executeWithoutResult(s -> groups.withdraw(memberId, groupId)));
        }
        ok &= step("대기 중 초대 취소", () -> tx.executeWithoutResult(s -> em.createNativeQuery(
                "UPDATE invitation SET status = 'CANCELLED' WHERE status = 'PENDING' AND (inviter_id = :id OR invitee_id = :id) "
                        + "AND id NOT IN (SELECT invitation_id FROM invitation_group_member)")
                .setParameter("id", memberId).executeUpdate()));
        for (Long invitationId : ids("SELECT i.id FROM invitation i WHERE i.status = 'APPROVED' "
                + "AND (i.inviter_id = :id OR i.invitee_id = :id) "
                + "AND NOT EXISTS (SELECT 1 FROM confirmed_invitation_meeting c WHERE c.invitation_id = i.id) "
                + "AND NOT EXISTS (SELECT 1 FROM invitation_group_member gm WHERE gm.invitation_id = i.id)", memberId)) {
            ok &= step("초대 방 나가기 invitation=" + invitationId, () -> tx.executeWithoutResult(s -> rooms.cancelInvitation(memberId, invitationId)));
        }
        return ok;
    }

    private boolean confirmedMeeting(Long postId) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM confirmed_meeting WHERE post_id = :p")
                .setParameter("p", postId).getSingleResult()).longValue() > 0;
    }

    private List<Long> ids(String sql, Long memberId) {
        return tx.execute(s -> longs(em.createNativeQuery(sql).setParameter("id", memberId).getResultList()));
    }

    private static List<Long> longs(List<?> rows) {
        return rows.stream().map(r -> ((Number) r).longValue()).toList();
    }

    private boolean step(String name, Runnable r) {
        try {
            r.run();
            return true;
        } catch (RuntimeException e) {
            log.warn("탈퇴 정리 실패, 나중에 다시 시도: {} ({})", name, e.toString());
            return false;
        }
    }
}
