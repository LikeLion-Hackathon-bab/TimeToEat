package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.plans.meeting.RoomLeaveService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * 탈퇴 뒤 다른 회원과 얽힌 활동을 정리한다. 탈퇴 커밋 뒤에 돌고, 실패하면 {@link WithdrawalSweeper} 가 다시 부른다.
 * 모든 단계는 여러 번 돌아도 결과가 같다(이미 정리된 행은 건너뜀).
 *
 * - 내가 연 모집 중(OPEN) 공고: 참여 행을 지우고 마감(MANUAL)한다. 대기실은 만들지 않는다(마감 이벤트를 내지 않음).
 *   참여자에게 알리는 일은 공고 취소 기능(알림 종류 추가)이 들어오면 그쪽으로 바꾼다.
 * - 내가 참여한 모집 중 공고: 참여 행을 지운다(아직 방이 없다).
 * - 내가 참여한 대기실(마감됐지만 확정 전 공고): 일반 나가기와 같게 처리한다(혼자 남으면 다시 모집, 소켓 방 정리).
 * - 대기 중(PENDING) 초대: 보낸 것·받은 것 모두 CANCELLED.
 * - 수락됐지만 확정 전 초대 방: 일반 나가기와 같게 CANCELLED + 소켓 방 정리.
 * - 확정된 약속은 여기서 건드리지 않는다. 참여자 칸에는 '탈퇴한 회원'으로 보인다(약속 취소·철회 기능이 들어오면 거기서 처리).
 */
@Slf4j
@Component
public class WithdrawalActivityCleanup {
    @PersistenceContext
    private EntityManager em;
    private final TransactionTemplate tx;
    private final RoomLeaveService rooms;

    public WithdrawalActivityCleanup(org.springframework.transaction.PlatformTransactionManager txManager, RoomLeaveService rooms) {
        // 탈퇴 커밋 뒤(AFTER_COMMIT)에도 부르므로 늘 새 트랜잭션으로 연다. 단계마다 따로 커밋해 한 단계 실패가 다른 단계를 되돌리지 않는다.
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.rooms = rooms;
    }

    /** @return 모든 단계가 오류 없이 끝났으면 true */
    public boolean run(Long memberId) {
        boolean ok = true;
        // 참여 행이 남은 마감 공고는 대기실 목록에 보이므로, 내 모집 중 공고의 참여 행을 먼저 지운다
        ok &= step("내 모집 중 공고 참여자 정리", () -> tx.executeWithoutResult(s -> em.createNativeQuery(
                "DELETE FROM participation WHERE post_id IN "
                        + "(SELECT id FROM (SELECT p.id FROM post p WHERE p.member_id = :id AND p.status = 'OPEN') o)")
                .setParameter("id", memberId).executeUpdate()));
        ok &= step("내 모집 중 공고 마감", () -> tx.executeWithoutResult(s -> em.createNativeQuery(
                "UPDATE post SET status = 'CLOSED', close_reason = 'MANUAL' WHERE member_id = :id AND status = 'OPEN'")
                .setParameter("id", memberId).executeUpdate()));
        ok &= step("모집 중 공고 참여 취소", () -> tx.executeWithoutResult(s -> em.createNativeQuery(
                "DELETE FROM participation WHERE member_id = :id AND post_id IN "
                        + "(SELECT id FROM (SELECT p.id FROM post p WHERE p.status = 'OPEN') o)")
                .setParameter("id", memberId).executeUpdate()));
        for (Long postId : ids("SELECT pa.post_id FROM participation pa JOIN post p ON p.id = pa.post_id "
                + "WHERE pa.member_id = :id AND p.status = 'CLOSED' "
                + "AND NOT EXISTS (SELECT 1 FROM confirmed_meeting c WHERE c.post_id = p.id)", memberId)) {
            ok &= step("대기실 나가기 post=" + postId, () -> tx.executeWithoutResult(s -> rooms.leaveAnnouncement(memberId, postId)));
        }
        ok &= step("대기 중 초대 취소", () -> tx.executeWithoutResult(s -> em.createNativeQuery(
                "UPDATE invitation SET status = 'CANCELLED' WHERE status = 'PENDING' AND (inviter_id = :id OR invitee_id = :id)")
                .setParameter("id", memberId).executeUpdate()));
        for (Long invitationId : ids("SELECT i.id FROM invitation i WHERE i.status = 'APPROVED' "
                + "AND (i.inviter_id = :id OR i.invitee_id = :id) "
                + "AND NOT EXISTS (SELECT 1 FROM confirmed_invitation_meeting c WHERE c.invitation_id = i.id)", memberId)) {
            ok &= step("초대 방 나가기 invitation=" + invitationId, () -> tx.executeWithoutResult(s -> rooms.cancelInvitation(memberId, invitationId)));
        }
        return ok;
    }

    @SuppressWarnings("unchecked")
    private List<Long> ids(String sql, Long memberId) {
        return tx.execute(s -> ((List<Number>) em.createNativeQuery(sql).setParameter("id", memberId).getResultList())
                .stream().map(Number::longValue).toList());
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
