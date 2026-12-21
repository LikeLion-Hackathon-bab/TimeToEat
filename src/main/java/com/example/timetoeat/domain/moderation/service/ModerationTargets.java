package com.example.timetoeat.domain.moderation.service;

import com.example.timetoeat.domain.moderation.dto.AdminReportDetail;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 신고 대상 미리보기. 다른 도메인 엔티티에 기대지 않으려고 필요한 칸만 읽는다. */
@Component
@RequiredArgsConstructor
class ModerationTargets {
    private final JdbcTemplate jdbc;

    AdminReportDetail.TargetPreview preview(ReportTargetType type, Long id) {
        return switch (type) {
            case ARTICLE -> one("select image_url, hidden_at from article where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, null, (String) r.get("image_url"), r.get("hidden_at") != null, id))
                    .orElse(gone());
            case COMMENT -> one("select content, hidden_at, article_id from article_comment where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, (String) r.get("content"), null, r.get("hidden_at") != null,
                            ((Number) r.get("article_id")).longValue()))
                    .orElse(gone());
            case POST -> one("select message, location from post where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, r.get("location") + " · " + r.get("message"), null, null, null))
                    .orElse(gone());
            case MEMBER -> one("select username from member where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, (String) r.get("username"), null, null, null))
                    .orElse(gone());
            case OWNER_NEWS -> one("select title, body, image_url, status from owner_news where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, r.get("title") + " · " + r.get("body"),
                            (String) r.get("image_url"), !"POSTED".equals(r.get("status")), null))
                    .orElse(gone());
            case MERCHANT -> one("select name from merchant where id = ?", id)
                    .map(r -> new AdminReportDetail.TargetPreview(true, (String) r.get("name"), null, null, null))
                    .orElse(gone());
        };
    }

    Optional<AdminReportDetail.Member> member(Long id) {
        return one("select id, username, status, role from member where id = ?", id)
                .map(r -> new AdminReportDetail.Member(((Number) r.get("id")).longValue(), (String) r.get("username"),
                        (String) r.get("status"), (String) r.get("role")));
    }

    private Optional<Map<String, Object>> one(String sql, Long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, id);
        return rows.stream().findFirst();
    }

    private static AdminReportDetail.TargetPreview gone() {
        return new AdminReportDetail.TargetPreview(false, null, null, null, null);
    }
}
