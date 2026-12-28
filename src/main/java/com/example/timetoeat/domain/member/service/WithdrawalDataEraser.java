package com.example.timetoeat.domain.member.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 탈퇴 회원의 개인정보와 회원에게만 딸린 데이터를 지운다. 탈퇴 트랜잭션 안에서 돈다(전부 지우거나 전부 그대로).
 *
 * 지우는 것: 로그인 기기·소셜 계정 연결·푸시 토큰, 취향·알레르기(건강 정보), 식사 가능 상태, 받은 알림,
 * 내가 일으켜 다른 회원에게 간 알림(본문에 내 이름이 있음: 좋아요·댓글·답글·태그·공고 참여·추천 가입·대기실 입장·초대·수락·거절),
 * 쿠폰, 챌린지 보상 기록, 공고 구독, 내 식사 인증 글(달린 댓글·좋아요·태그·식사 기록은 DB가 같이 지움),
 * 내가 누른 좋아요(글의 좋아요 수도 맞춤), 내가 태그된 표시, 쓰지 않은 추천 코드, 약속 '못 갔어요' 기록,
 * 내가 한 차단, 친구 끊기 기록, 알림 설정, 피드에서 숨긴 글, 내가 쓴 신고 내용, 공고·초대에 쓴 한마디.
 *
 * 남기는 것: 남의 글에 단 댓글(작성자는 '탈퇴한 회원'), 이미 쓰인 추천 코드(상대의 가입 기록),
 * 공고·참여·초대·확정 약속 행(상대의 기록, 정리는 {@link WithdrawalActivityCleanup}), 약속 '참석' 기록(상대의 완료 기록), 약관 동의 이력,
 * 남이 나를 한 차단(내 댓글을 계속 숨김), 신고 행(내용 없이). 개인정보 처리방침 2번과 맞춰 둔다.
 *
 * 표 이름은 엔티티의 @Table 과 같다. 표가 아직 없는 환경(예: 새 기능 표)은 건너뛴다.
 */
@Slf4j
@Component
public class WithdrawalDataEraser {
    @PersistenceContext
    private EntityManager em;

    /** 내가 마지막으로 남은 사장님·직원인 가게 */
    private static final String LAST_STAFF = "SELECT s.merchant_id FROM merchant_staff s WHERE s.member_id = :id "
                    + "AND NOT EXISTS (SELECT 1 FROM merchant_staff o WHERE o.merchant_id = s.merchant_id AND o.member_id <> :id)";

    /** 순서가 중요하다: 자식 행 → 부모 행. 각 문장은 회원 번호 하나를 :id 로 받는다. */
    static final List<String[]> STATEMENTS = List.of(
            new String[]{"refresh_token", "DELETE FROM refresh_token WHERE member_id = :id"},
            new String[]{"social_account", "DELETE FROM social_account WHERE member_id = :id"},
            new String[]{"push_token", "DELETE FROM push_token WHERE member_id = :id"},
            new String[]{"member_food_preference", "DELETE FROM member_food_preference WHERE member_id = :id"},
            new String[]{"member_custom_allergy", "DELETE FROM member_custom_allergy WHERE member_id = :id"},
            new String[]{"member_custom_food", "DELETE FROM member_custom_food WHERE member_id = :id"},
            new String[]{"member_preference_profile", "DELETE FROM member_preference_profile WHERE member_id = :id"},
            new String[]{"menu_recommendation_feedback", "DELETE FROM menu_recommendation_feedback WHERE member_id = :id"},
            new String[]{"menu_recommendation", "DELETE FROM menu_recommendation WHERE member_id = :id"},
            new String[]{"member_meal_status", "DELETE FROM member_meal_status WHERE member_id = :id"},
            new String[]{"notification", "DELETE FROM notification WHERE receiver_id = :id"},
            // 쿠폰 사용 코드(#355)는 쿠폰을 가리키므로 쿠폰보다 먼저
            new String[]{"coupon_redemption", "DELETE FROM coupon_redemption WHERE member_id = :id"},
            // 가게에 나 말고 사장님·직원이 없으면 가게 등록을 끝낸다(사장님 약관 5장, #805): 게시 중인 소식을 내리고
            // 가게를 CLOSED 로 바꾸며 주소·전화·카카오맵 링크를 지운다. 이름은 쓰인 쿠폰 기록에 보이도록 남긴다.
            // 직원이 없으니 쿠폰 사용 승인은 더 할 수 없고, 받지 못한 사용 코드는 시간이 지나 끝난다.
            // 직원 행을 지우기 전에 돈다.
            new String[]{"merchant_staff", "UPDATE owner_news SET status = 'DELETED', updated_at = NOW(6) "
                    + "WHERE status IN ('POSTED', 'HIDDEN') AND merchant_id IN (" + LAST_STAFF + ")"},
            new String[]{"merchant_staff", "UPDATE merchant SET status = 'CLOSED', updated_at = NOW(6), address = NULL, phone = NULL, "
                    + "kakao_place_id = NULL, kakao_place_url = NULL WHERE status IN ('APPROVED', 'SUSPENDED') "
                    + "AND id IN (" + LAST_STAFF + ")"},
            new String[]{"merchant_staff", "DELETE FROM merchant_staff WHERE member_id = :id"},
            // 사장님 웹(#805): 내가 쓴 소식은 게시 중이든 운영자가 내렸든 DELETED 로 바꿔 30일 뒤 지운다(OwnerDocumentSweeper).
            // 운영자 처리 기록은 moderation_action 에 따로 남는다. 확인 중·반려된 가게는 반려로 두고 주소·전화·지도 링크를 지운 뒤,
            // 쓰인 곳이 없는 가게 행은 지우고(신청 행은 CASCADE) 남은 신청 행(사업자번호 HMAC·등록증 사진 주소)을 지운다
            new String[]{"owner_news", "UPDATE owner_news SET status = 'DELETED', updated_at = NOW(6) WHERE author_id = :id AND status IN ('POSTED', 'HIDDEN')"},
            new String[]{"owner_application", "UPDATE merchant SET status = 'REJECTED', updated_at = NOW(6), address = NULL, phone = NULL, "
                    + "kakao_place_id = NULL, kakao_place_url = NULL WHERE status IN ('PENDING', 'REJECTED') "
                    + "AND id IN (SELECT merchant_id FROM owner_application WHERE member_id = :id)"},
            new String[]{"owner_application", "DELETE FROM merchant WHERE status IN ('PENDING', 'REJECTED') "
                    + "AND id IN (SELECT a.merchant_id FROM owner_application a WHERE a.member_id = :id) "
                    + "AND NOT EXISTS (SELECT 1 FROM owner_application o WHERE o.merchant_id = merchant.id AND o.member_id <> :id) "
                    + "AND NOT EXISTS (SELECT 1 FROM merchant_staff s WHERE s.merchant_id = merchant.id) "
                    + "AND NOT EXISTS (SELECT 1 FROM owner_news n WHERE n.merchant_id = merchant.id) "
                    + "AND NOT EXISTS (SELECT 1 FROM member_coupon c WHERE c.merchant_id = merchant.id) "
                    + "AND NOT EXISTS (SELECT 1 FROM coupon_redemption r WHERE r.merchant_id = merchant.id)"},
            new String[]{"owner_application", "DELETE FROM owner_application WHERE member_id = :id"},
            // 내가 일으켜 남에게 간 알림. 본문에 보낼 때의 내 이름("홍길동님이 ...")과 댓글 앞부분이 들어 있다.
            // 누가 일으켰는지는 중복 방지 키(dedup_key)나 주소로 찾는다(NotificationTriggerRecorder 의 키 모양과 같다).
            // 내 글·댓글을 지우기 전에 돈다.
            // 키 끝(회원 번호)과 비교할 때 양쪽 콜레이션을 utf8mb4_bin 으로 맞춘다. 표(utf8mb4_unicode_ci)와
            // 연결(드라이버 기본 utf8mb4_0900_ai_ci)이 다르면 MySQL 이 비교를 거절해 탈퇴가 500 이 됐다(#498).
            // 표가 utf8mb3 여도 utf8mb4_bin 을 붙일 수 있게 컬럼 쪽도 utf8mb4 로 바꾼다.
            new String[]{"notification", "DELETE FROM notification WHERE type IN ('POST_LIKED', 'ANNOUNCEMENT_JOINED', 'WAITING_NUDGE') "
                    + "AND CONVERT(SUBSTRING_INDEX(dedup_key, ':', -1) USING utf8mb4) COLLATE utf8mb4_bin "
                    + "= CONVERT(:id USING utf8mb4) COLLATE utf8mb4_bin"},
            new String[]{"notification", "DELETE FROM notification WHERE type IN ('COMMENT_CREATED', 'REPLY_CREATED') "
                    + "AND dedup_key IN (SELECT CONCAT(t.type, ':', c.id) FROM article_comment c "
                    + "CROSS JOIN (SELECT 'COMMENT_CREATED' AS type UNION ALL SELECT 'REPLY_CREATED') t WHERE c.author_id = :id)"},
            new String[]{"notification", "DELETE FROM notification WHERE type = 'POST_TAGGED' "
                    + "AND url IN (SELECT CONCAT('/post/', a.id) FROM article a WHERE a.author_id = :id)"},
            new String[]{"notification", "DELETE FROM notification WHERE type = 'REFERRAL_ACTIVITY' "
                    + "AND dedup_key IN (SELECT CONCAT('REFERRAL_ACTIVITY:', r.id) FROM referral_code r WHERE r.used_by_id = :id)"},
            // 초대 보냄(내가 초대한 사람에게). 키는 INVITATION_SENT:{보낸 사람}:{받는 사람}:{시각}(NotificationEventRecorder).
            // 초대 번호로 찾으면 하나도 맞지 않았다(#508). 끝의 ':' 까지 붙여 id 7 탈퇴에 id 77 알림이 지워지지 않게 한다.
            new String[]{"notification", "DELETE FROM notification WHERE type = 'INVITATION_SENT' "
                    + "AND dedup_key LIKE CONCAT('INVITATION_SENT:', :id, ':%')"},
            // 수락·거절(나를 초대한 사람에게). 키는 INVITATION_*:{초대}.
            new String[]{"notification", "DELETE FROM notification WHERE type IN ('INVITATION_ACCEPTED', 'INVITATION_REJECTED') "
                    + "AND dedup_key IN (SELECT CONCAT(t.type, ':', i.id) FROM invitation i "
                    + "CROSS JOIN (SELECT 'INVITATION_ACCEPTED' AS type UNION ALL SELECT 'INVITATION_REJECTED') t WHERE i.invitee_id = :id)"},
            // 대기실 입장 알림은 키에 들어온 사람이 없다. 내가 있던 방의 알림 중 내 이름으로 시작하는 것을 지운다.
            // 이름을 지우기 전(탈퇴 트랜잭션)에만 맞는다. 참여 행도 아직 남아 있다.
            new String[]{"notification", "DELETE FROM notification WHERE type = 'MEETING_COORDINATING' "
                    + "AND LEFT(body, CHAR_LENGTH((SELECT m.username FROM member m WHERE m.id = :id)) + 3) "
                    + "= CONCAT((SELECT m.username FROM member m WHERE m.id = :id), '님이 ') "
                    + "AND (url IN (SELECT CONCAT('/announcement/waiting/', pa.post_id) FROM participation pa WHERE pa.member_id = :id) "
                    + "OR url IN (SELECT CONCAT('/announcement/waiting/', p.id) FROM post p WHERE p.member_id = :id) "
                    + "OR url IN (SELECT CONCAT('/invitation/waiting/', i.id) FROM invitation i WHERE i.inviter_id = :id) "
                    + "OR url IN (SELECT CONCAT('/invitation/waiting/', i.id) FROM invitation i WHERE i.invitee_id = :id)) "
                    // 같은 방에 이름이 같은 다른 회원이 있으면 누가 들어온 알림인지 알 수 없으므로 남긴다
                    // (이미 '탈퇴한 회원'으로 바뀐 뒤 다시 지울 때, 그 이름의 다른 회원이 있는 경우도 같다).
                    + "AND NOT EXISTS (SELECT 1 FROM member o WHERE o.id <> :id "
                    + "AND o.username = (SELECT m.username FROM member m WHERE m.id = :id) "
                    + "AND (notification.url IN (SELECT CONCAT('/announcement/waiting/', pa2.post_id) FROM participation pa2 WHERE pa2.member_id = o.id) "
                    + "OR notification.url IN (SELECT CONCAT('/announcement/waiting/', p2.id) FROM post p2 WHERE p2.member_id = o.id) "
                    + "OR notification.url IN (SELECT CONCAT('/invitation/waiting/', i2.id) FROM invitation i2 WHERE i2.inviter_id = o.id OR i2.invitee_id = o.id)))"},
            new String[]{"member_coupon", "DELETE FROM member_coupon WHERE member_id = :id"},
            new String[]{"inquiry", "DELETE FROM inquiry WHERE member_id = :id"},
            new String[]{"challenge_reward_history", "DELETE FROM challenge_reward_history WHERE member_id = :id"},
            new String[]{"subscription", "DELETE FROM subscription WHERE member_id = :id"},
            // 승인제 공고 참가 신청(대기·처리 기록). 남아 있으면 작성자가 탈퇴 회원을 승인할 수 있다
            new String[]{"participation_request", "DELETE FROM participation_request WHERE member_id = :id"},
            // 친구 요청(#352): 주고받은 요청과 요청 수락으로 맺은 친구 관계
            new String[]{"friend_request", "DELETE FROM friend_request WHERE requester_id = :id OR receiver_id = :id"},
            new String[]{"friendship", "DELETE FROM friendship WHERE member_low_id = :id OR member_high_id = :id"},
            new String[]{"data_export_request", "DELETE FROM data_export_request WHERE member_id = :id"},
            // 남의 글에 누른 좋아요: 수를 먼저 줄이고 행을 지운다
            new String[]{"article_like", "UPDATE article SET like_count = GREATEST(like_count - 1, 0) "
                    + "WHERE author_id <> :id AND id IN (SELECT article_id FROM article_like WHERE member_id = :id)"},
            new String[]{"article_like", "DELETE FROM article_like WHERE member_id = :id"},
            new String[]{"article_tag", "DELETE FROM article_tag WHERE tagged_member_id = :id"},
            new String[]{"meal_log", "DELETE FROM meal_log WHERE member_id = :id"},
            // 약속 참석 기록(#428): '못 갔어요'는 본인만 보는 기록이라 지운다. '참석'은 함께 먹은 상대의 완료 기록이라
            // 확정 약속 행처럼 남긴다(이름은 '탈퇴한 회원'으로 보인다). 지우면 상대의 지난 약속이 완료 안 됨으로 바뀐다.
            new String[]{"meeting_attendance", "DELETE FROM meeting_attendance WHERE member_id = :id AND attended = 0"},
            // 내 글. 달린 댓글·좋아요·태그·식사 기록은 ON DELETE CASCADE 로 같이 지워진다.
            new String[]{"article", "DELETE FROM article WHERE author_id = :id"},
            new String[]{"referral_code", "DELETE FROM referral_code WHERE inviter_id = :id AND used_by_id IS NULL"},
            // 차단·친구 끊기·알림 설정·숨긴 글은 탈퇴한 사람에게 더는 쓸 일이 없다(개인정보 처리방침 2번).
            // 내가 한 차단만 지운다. 남이 나를 한 차단은 남겨야 '탈퇴한 회원'으로 남은 내 댓글이 그 사람에게 계속 숨겨진다.
            new String[]{"member_block", "DELETE FROM member_block WHERE blocker_id = :id"},
            new String[]{"article_feed_hide", "DELETE FROM article_feed_hide WHERE member_id = :id"},
            new String[]{"friend_unlink", "DELETE FROM friend_unlink WHERE member_low_id = :id OR member_high_id = :id"},
            new String[]{"notification_setting", "DELETE FROM notification_setting WHERE member_id = :id"},
            // 신고 행은 되풀이되는 문제를 보려고 남기되, 내가 직접 쓴 신고 내용은 지운다.
            new String[]{"report", "UPDATE report SET detail = NULL WHERE reporter_id = :id AND detail IS NOT NULL"},
            // 공고·초대 행은 상대의 기록이라 남기되, 내가 자유롭게 쓴 한마디는 지운다.
            new String[]{"post", "UPDATE post SET message = '' WHERE member_id = :id AND message <> ''"},
            new String[]{"invitation", "UPDATE invitation SET message = NULL WHERE inviter_id = :id AND message IS NOT NULL"},
            new String[]{"invitation_group", "UPDATE invitation_group SET message = NULL WHERE inviter_id = :id AND message IS NOT NULL"}
    );

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Integer> erase(Long memberId) {
        em.flush();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String[] st : STATEMENTS) {
            if (!tableExists(st[0])) continue;
            int n = em.createNativeQuery(st[1]).setParameter("id", memberId).executeUpdate();
            counts.merge(st[0], n, Integer::sum);
        }
        em.clear(); // 지운 행이 영속성 컨텍스트에 남지 않게
        log.info("탈퇴 개인정보 삭제 member={} rows={}", memberId, counts);
        return counts;
    }

    /** 있는 표만 기억한다. 없는 표는 앱이 떠 있는 동안 마이그레이션으로 생길 수 있어 매번 다시 본다. */
    private final java.util.Set<String> tables = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public boolean tableExists(String table) {
        if (tables.contains(table)) return true;
        Number n = (Number) em.createNativeQuery(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = :t")
                .setParameter("t", table).getSingleResult();
        if (n.longValue() == 0) return false;
        tables.add(table);
        return true;
    }

    /**
     * 탈퇴 커밋 전에 이미 회원 행을 읽어 둔 요청이 뒤늦게 저장해 이름 등을 되돌린 경우를 바로잡는다.
     * 정리 재실행({@link WithdrawalSweeper})에서 부른다. 여러 번 해도 같다.
     */
    public int reapplyAnonymization(Long memberId) {
        return em.createNativeQuery("UPDATE member SET status = 'WITHDRAWN', username = :name, "
                        + "email = CONCAT('withdrawn-', id, '@deleted.invalid'), profile_image_url = NULL, bio = NULL, age = 0, "
                        + "preferred_menus = NULL, disliked_menus = NULL WHERE id = :id")
                .setParameter("name", com.example.timetoeat.domain.member.entity.MemberEntity.WITHDRAWN_NAME)
                .setParameter("id", memberId).executeUpdate();
    }
}
