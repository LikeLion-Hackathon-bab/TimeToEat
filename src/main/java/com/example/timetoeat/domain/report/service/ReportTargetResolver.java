package com.example.timetoeat.domain.report.service;

import com.example.timetoeat.domain.report.entity.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** 신고 대상이 있는지 보고, 그 대상을 쓴 회원 id를 찾는다. 다른 도메인 엔티티에 기대지 않으려고 id만 읽는다. */
@Component
@RequiredArgsConstructor
public class ReportTargetResolver {
    private final JdbcTemplate jdbc;

    public Optional<Long> ownerOf(ReportTargetType type, Long targetId) {
        String sql = switch (type) {
            case MEMBER -> "select id from member where id = ?";
            case ARTICLE -> "select author_id from article where id = ?";
            case COMMENT -> "select author_id from article_comment where id = ?";
            case POST -> "select member_id from post where id = ?";
        };
        List<Long> rows = jdbc.queryForList(sql, Long.class, targetId);
        return rows.stream().findFirst();
    }
}
