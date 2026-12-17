package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

/**
 * 내려받기 파일 내용. 호출한 트랜잭션 안에서 DB를 읽어 만든다(사본 저장 안 함).
 * 다른 회원은 닉네임만 넣는다. 다른 회원의 메일·알레르기·사진 주소는 넣지 않는다.
 * 아직 없는 표(다른 기능이 만드는 표)는 information_schema 로 확인해 건너뛴다.
 */
@Component
@RequiredArgsConstructor
public class DataExportFileBuilder {
    private final JdbcTemplate jdbc;
    private final FriendDirectory friends;
    private final ObjectMapper objectMapper;

    public Map<String, Object> build(Long memberId, OffsetDateTime exportedAt) {
        Set<String> tables = existingTables();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportedAt", exportedAt);
        out.put("member", member(memberId));
        out.put("preferences", preferences(memberId));
        out.put("articles", articles(memberId));
        out.put("comments", list("SELECT article_id, content, created_at FROM article_comment WHERE author_id = ? "
                + "ORDER BY created_at, id", (rs, i) -> row(
                "articleId", rs.getLong("article_id"),
                "content", rs.getString("content"),
                "createdAt", dateTime(rs, "created_at")), memberId));
        out.put("taggedIn", list("SELECT a.id, a.meal_date, m.username FROM article_tag t "
                + "JOIN article a ON a.id = t.article_id JOIN member m ON m.id = a.author_id "
                + "WHERE t.tagged_member_id = ? ORDER BY a.meal_date DESC, a.id DESC", (rs, i) -> row(
                "articleId", rs.getLong("id"),
                "mealDate", rs.getObject("meal_date", LocalDate.class),
                "authorNickname", rs.getString("username")), memberId));
        out.put("posts", list("SELECT id, status, location, message, target_count, meeting_at, expired_at, close_reason, created_at "
                + "FROM post WHERE member_id = ? ORDER BY created_at DESC, id DESC", (rs, i) -> row(
                "id", rs.getLong("id"),
                "status", rs.getString("status"),
                "location", rs.getString("location"),
                "message", rs.getString("message"),
                "targetCount", rs.getInt("target_count"),
                "meetingAt", dateTime(rs, "meeting_at"),
                "expiredAt", dateTime(rs, "expired_at"),
                "closeReason", rs.getString("close_reason"),
                "createdAt", dateTime(rs, "created_at")), memberId));
        out.put("participations", list("SELECT p.id, m.username, p.location, p.message, p.meeting_at, p.status FROM participation pa "
                + "JOIN post p ON p.id = pa.post_id JOIN member m ON m.id = p.member_id "
                + "WHERE pa.member_id = ? ORDER BY p.meeting_at DESC, p.id DESC", (rs, i) -> row(
                "postId", rs.getLong("id"),
                "ownerNickname", rs.getString("username"),
                "location", rs.getString("location"),
                "message", rs.getString("message"),
                "meetingAt", dateTime(rs, "meeting_at"),
                "postStatus", rs.getString("status")), memberId));
        out.put("invitations", invitations(memberId));
        out.put("meetings", meetings(memberId));
        out.put("coupons", list("SELECT title, shop_name, type, condition_text, expires_at, used_at, created_at "
                + "FROM member_coupon WHERE member_id = ? ORDER BY created_at, id", (rs, i) -> row(
                "title", rs.getString("title"),
                "shopName", rs.getString("shop_name"),
                "type", rs.getString("type"),
                "conditionText", rs.getString("condition_text"),
                "expiresAt", rs.getObject("expires_at", LocalDate.class),
                "usedAt", dateTime(rs, "used_at"),
                "createdAt", dateTime(rs, "created_at")), memberId));
        if (tables.contains("notification_setting")) out.put("notificationSettings", notificationSettings(memberId));
        if (tables.contains("menu_recommendation")) {
            out.put("recommendations", recommendations(memberId, tables.contains("menu_recommendation_feedback")));
        }
        if (tables.contains("inquiry")) out.put("inquiries", inquiries(memberId));
        out.put("friends", friends.friendsOf(memberId).stream()
                .map(f -> row("nickname", f.getUsername())).toList());
        return out;
    }

    private Set<String> existingTables() {
        Set<String> names = new HashSet<>();
        for (String n : jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class)) {
            names.add(n.toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private Map<String, Object> member(Long memberId) {
        return jdbc.query("SELECT id, username, email, bio, created_at FROM member WHERE id = ?", (rs, i) -> row(
                "id", rs.getLong("id"),
                "nickname", rs.getString("username"),
                "email", rs.getString("email"),
                "intro", rs.getString("bio"),
                "createdAt", dateTime(rs, "created_at")), memberId).stream().findFirst().orElse(null);
    }

    private Map<String, Object> preferences(Long memberId) {
        Map<String, List<Map<String, Object>>> byType = new HashMap<>();
        jdbc.query("SELECT p.type, f.code, f.label FROM member_food_preference p JOIN food_code f ON f.code = p.food_code "
                + "WHERE p.member_id = ? ORDER BY p.id", rs -> {
            byType.computeIfAbsent(rs.getString("type"), k -> new ArrayList<>())
                    .add(row("code", rs.getString("code"), "label", rs.getString("label")));
        }, memberId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("likes", byType.getOrDefault("LIKE", List.of()));
        out.put("dislikes", byType.getOrDefault("DISLIKE", List.of()));
        out.put("allergies", byType.getOrDefault("ALLERGY", List.of()));
        out.put("customAllergies", jdbc.queryForList(
                "SELECT label FROM member_custom_allergy WHERE member_id = ? ORDER BY sort_order, id", String.class, memberId));
        return out;
    }

    private List<Map<String, Object>> articles(Long memberId) {
        Map<Long, List<String>> meals = new HashMap<>();
        jdbc.query("SELECT ml.article_id, ml.label FROM meal_log ml JOIN article a ON a.id = ml.article_id "
                + "WHERE a.author_id = ? AND ml.member_id = ? ORDER BY ml.id", rs -> {
            meals.computeIfAbsent(rs.getLong("article_id"), k -> new ArrayList<>()).add(rs.getString("label"));
        }, memberId, memberId);
        // 같이 먹은 메뉴는 반찬(SIDE)까지 모두 내 기록이다. 대표 기록(meal_log)이 있는 글만, 대표 뒤에 붙인다
        jdbc.query("SELECT e.article_id, e.label FROM meal_extra e JOIN article a ON a.id = e.article_id "
                + "JOIN meal_log ml ON ml.article_id = e.article_id AND ml.member_id = ? "
                + "WHERE a.author_id = ? AND e.code <> ml.code ORDER BY e.id", rs -> {
            meals.computeIfAbsent(rs.getLong("article_id"), k -> new ArrayList<>()).add(rs.getString("label"));
        }, memberId, memberId);
        Map<Long, List<String>> tagged = new HashMap<>();
        jdbc.query("SELECT t.article_id, m.username FROM article_tag t JOIN article a ON a.id = t.article_id "
                + "JOIN member m ON m.id = t.tagged_member_id WHERE a.author_id = ? ORDER BY t.id", rs -> {
            tagged.computeIfAbsent(rs.getLong("article_id"), k -> new ArrayList<>()).add(rs.getString("username"));
        }, memberId);
        return list("SELECT id, meal_date, meal_time, place_id, restaurant_query, restaurant_label, "
                + "restaurant_place_url, image_url, like_count, comment_count, created_at FROM article "
                + "WHERE author_id = ? ORDER BY created_at DESC, id DESC", (rs, i) -> {
            long id = rs.getLong("id");
            Map<String, Object> restaurant = rs.getString("place_id") == null ? null : row(
                    "placeId", rs.getString("place_id"),
                    "name", rs.getString("restaurant_label"),
                    "searchQuery", rs.getString("restaurant_query"),
                    "placeUrl", rs.getString("restaurant_place_url"));
            return row(
                    "id", id,
                    "mealDate", rs.getObject("meal_date", LocalDate.class),
                    "mealTime", rs.getObject("meal_time", LocalTime.class),
                    "restaurant", restaurant,
                    "imageUrl", rs.getString("image_url"),
                    "meals", meals.getOrDefault(id, List.of()),
                    "taggedNicknames", tagged.getOrDefault(id, List.of()),
                    "likeCount", rs.getInt("like_count"),
                    "commentCount", rs.getInt("comment_count"),
                    "createdAt", dateTime(rs, "created_at"));
        }, memberId);
    }

    /** 상대는 닉네임만 */
    private List<Map<String, Object>> invitations(Long memberId) {
        return list("SELECT i.id, i.inviter_id, mi.username inviter_name, mr.username invitee_name, i.message, i.status, i.created_at "
                + "FROM invitation i JOIN member mi ON mi.id = i.inviter_id JOIN member mr ON mr.id = i.invitee_id "
                + "WHERE i.inviter_id = ? OR i.invitee_id = ? ORDER BY i.created_at DESC, i.id DESC", (rs, i) -> {
            boolean sent = rs.getLong("inviter_id") == memberId;
            return row(
                    "id", rs.getLong("id"),
                    "direction", sent ? "SENT" : "RECEIVED",
                    "counterpartNickname", rs.getString(sent ? "invitee_name" : "inviter_name"),
                    "message", rs.getString("message"),
                    "status", rs.getString("status"),
                    "createdAt", dateTime(rs, "created_at"));
        }, memberId, memberId);
    }

    private List<Map<String, Object>> meetings(Long memberId) {
        List<Map<String, Object>> out = new ArrayList<>(list("SELECT p.id, p.meeting_at, p.location, cm.restaurant "
                + "FROM confirmed_meeting cm JOIN post p ON p.id = cm.post_id WHERE p.member_id = ? "
                + "OR EXISTS (SELECT 1 FROM participation pa WHERE pa.post_id = p.id AND pa.member_id = ?)", (rs, i) -> row(
                "type", "POST",
                "postId", rs.getLong("id"),
                "meetingAt", dateTime(rs, "meeting_at"),
                "location", rs.getString("location"),
                "restaurant", rs.getString("restaurant")), memberId, memberId));
        out.addAll(list("SELECT c.invitation_id, c.meeting_at, c.location, c.restaurant FROM confirmed_invitation_meeting c "
                + "JOIN invitation i ON i.id = c.invitation_id WHERE i.inviter_id = ? OR i.invitee_id = ?", (rs, i) -> row(
                "type", "INVITATION",
                "invitationId", rs.getLong("invitation_id"),
                "meetingAt", dateTime(rs, "meeting_at"),
                "location", rs.getString("location"),
                "restaurant", rs.getString("restaurant")), memberId, memberId));
        out.sort(Comparator.comparing((Map<String, Object> m) -> (LocalDateTime) m.get("meetingAt"),
                Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    /** 행이 없으면 null(서버 기본값을 쓰는 중) */
    private Map<String, Object> notificationSettings(Long memberId) {
        return jdbc.query("SELECT push_enabled, activity_enabled, meal_enabled, benefit_enabled, news_enabled, "
                + "quiet_enabled, quiet_start, quiet_end, updated_at FROM notification_setting WHERE member_id = ?", (rs, i) -> row(
                "pushEnabled", rs.getBoolean("push_enabled"),
                "activityEnabled", rs.getBoolean("activity_enabled"),
                "mealEnabled", rs.getBoolean("meal_enabled"),
                "benefitEnabled", rs.getBoolean("benefit_enabled"),
                "newsEnabled", rs.getBoolean("news_enabled"),
                "quietEnabled", rs.getBoolean("quiet_enabled"),
                "quietStart", rs.getObject("quiet_start", LocalTime.class),
                "quietEnd", rs.getObject("quiet_end", LocalTime.class),
                "updatedAt", dateTime(rs, "updated_at")), memberId).stream().findFirst().orElse(null);
    }

    private List<Map<String, Object>> recommendations(Long memberId, boolean withFeedback) {
        Map<Long, List<Map<String, Object>>> feedback = new HashMap<>();
        if (withFeedback) {
            jdbc.query("SELECT recommendation_id, type, code, label, created_at FROM menu_recommendation_feedback "
                    + "WHERE member_id = ? ORDER BY id", rs -> {
                String code = rs.getString("code");
                feedback.computeIfAbsent(rs.getLong("recommendation_id"), k -> new ArrayList<>()).add(row(
                        "type", rs.getString("type"),
                        "code", code == null || code.isEmpty() ? null : code,
                        "label", rs.getString("label"),
                        "createdAt", dateTime(rs, "created_at")));
            }, memberId);
        }
        return list("SELECT id, recent_mode, items_json, excluded_codes_json, selected_code, selected_label, selected_at, created_at "
                + "FROM menu_recommendation WHERE member_id = ? ORDER BY created_at DESC, id DESC", (rs, i) -> {
            long id = rs.getLong("id");
            String selectedCode = rs.getString("selected_code");
            return row(
                    "id", id,
                    "createdAt", dateTime(rs, "created_at"),
                    "recentMode", rs.getString("recent_mode"),
                    "items", json(rs.getString("items_json")),
                    "excludedCodes", json(rs.getString("excluded_codes_json")),
                    "selected", selectedCode == null ? null : row(
                            "code", selectedCode,
                            "label", rs.getString("selected_label"),
                            "selectedAt", dateTime(rs, "selected_at")),
                    "feedback", feedback.getOrDefault(id, List.of()));
        }, memberId);
    }

    private List<Map<String, Object>> inquiries(Long memberId) {
        return list("SELECT id, category, title, content, reply_email, app_version, status, answer, created_at, answered_at "
                + "FROM inquiry WHERE member_id = ? ORDER BY created_at DESC, id DESC", (rs, i) -> row(
                "id", rs.getLong("id"),
                "category", rs.getString("category"),
                "title", rs.getString("title"),
                "content", rs.getString("content"),
                "replyEmail", rs.getString("reply_email"),
                "appVersion", rs.getString("app_version"),
                "status", rs.getString("status"),
                "answer", rs.getString("answer"),
                "createdAt", dateTime(rs, "created_at"),
                "answeredAt", dateTime(rs, "answered_at")), memberId);
    }

    /** 저장된 JSON 문자열은 그대로 펼친다. 깨진 값이면 문자열로 둔다. */
    private Object json(String raw) {
        if (raw == null) return null;
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            return raw;
        }
    }

    private List<Map<String, Object>> list(String sql, org.springframework.jdbc.core.RowMapper<Map<String, Object>> mapper, Object... args) {
        return jdbc.query(sql, mapper, args);
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class);
    }

    /** 키 순서를 지키는 Map(값 null 도 넣는다) */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
