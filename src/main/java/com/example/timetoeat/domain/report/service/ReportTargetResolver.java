package com.example.timetoeat.domain.report.service;

import com.example.timetoeat.domain.report.entity.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 신고 대상이 있는지 보고, 그 대상을 쓴 회원 id를 찾는다. 다른 도메인 엔티티에 기대지 않으려고 id만 읽는다. */
@Component
@RequiredArgsConstructor
public class ReportTargetResolver {
    private final JdbcTemplate jdbc;

    /** 숨긴 윗댓글을 찾아 몇 단계까지 올라갈지. 답글 깊이는 몇 단계뿐이라 넉넉한 상한이다(잘못된 순환 방지). */
    private static final int MAX_COMMENT_DEPTH = 50;

    /**
     * 신고 대상을 쓴 회원 id. 대상이 없으면 빈 값.
     * 댓글은 화면에 보이지 않는 것도 없는 것으로 본다: 지운 댓글(답글이 있어 자리만 남은 것 포함), 관리자가 숨긴 댓글,
     * 숨긴 댓글 아래 답글(어느 깊이든). 숨김은 댓글 목록(ArticleQueryService.getCommentsFlat)이 빼는 기준과 같고,
     * 자리만 남은 지운 댓글은 내용이 비어 신고할 것이 없어 행이 없는 지운 댓글과 같게 본다.
     * 그래야 신고 응답(201/409 와 404)으로 댓글이 숨겨졌는지 드러나지 않는다(#633 의 글 숨김과 같은 방식).
     */
    public Optional<Long> ownerOf(ReportTargetType type, Long targetId) {
        if (type == ReportTargetType.COMMENT) return visibleCommentAuthor(targetId);
        String sql = switch (type) {
            case MEMBER -> "select id from member where id = ?";
            case ARTICLE -> "select author_id from article where id = ?";
            case COMMENT -> throw new IllegalStateException("위에서 처리");
            case POST -> "select member_id from post where id = ?";
            // 게시 중인 승인된 가게의 사장님 소식만. 내린 소식이 있는지 드러나지 않게 없는 것과 같게 본다
            case OWNER_NEWS -> "select n.author_id from owner_news n join merchant m on m.id = n.merchant_id"
                    + " where n.id = ? and n.status = 'POSTED' and m.status = 'APPROVED'";
            case MERCHANT -> null;
        };
        if (sql == null) return Optional.empty();
        List<Long> rows = jdbc.queryForList(sql, Long.class, targetId);
        return rows.stream().findFirst();
    }

    private Optional<Long> visibleCommentAuthor(Long commentId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select author_id, parent_id, hidden_at, deleted_at from article_comment where id = ?", commentId);
        if (rows.isEmpty()) return Optional.empty();
        Map<String, Object> target = rows.get(0);
        if (target.get("hidden_at") != null || target.get("deleted_at") != null) return Optional.empty();
        Object parent = target.get("parent_id");
        for (int depth = 0; parent != null && depth < MAX_COMMENT_DEPTH; depth++) {
            List<Map<String, Object>> up = jdbc.queryForList(
                    "select parent_id, hidden_at from article_comment where id = ?", ((Number) parent).longValue());
            if (up.isEmpty()) break;
            if (up.get(0).get("hidden_at") != null) return Optional.empty();
            parent = up.get(0).get("parent_id");
        }
        return Optional.of(((Number) target.get("author_id")).longValue());
    }

    /** 신고 대상이 걸린 식사 인증 글 id. 글이면 그 글, 댓글이면 댓글이 달린 글. 나머지는 없음. */
    public Optional<Long> articleOf(ReportTargetType type, Long targetId) {
        return switch (type) {
            case ARTICLE -> Optional.of(targetId);
            case COMMENT -> jdbc.queryForList("select article_id from article_comment where id = ?", Long.class, targetId)
                    .stream().findFirst();
            case MEMBER, POST, OWNER_NEWS, MERCHANT -> Optional.empty();
        };
    }
}
