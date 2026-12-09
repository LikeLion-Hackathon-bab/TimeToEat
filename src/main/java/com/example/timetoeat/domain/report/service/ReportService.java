package com.example.timetoeat.domain.report.service;

import com.example.timetoeat.domain.article.service.ArticleAccess;
import com.example.timetoeat.domain.report.dto.CreateReportRequest;
import com.example.timetoeat.domain.report.dto.ReportResponse;
import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.exception.ReportErrorCode;
import com.example.timetoeat.domain.report.repository.ReportRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ReportService {
    /** 하루(24시간) 신고 상한. 신고를 도배해 관리자 목록을 덮는 것을 막는다. */
    static final int DAILY_LIMIT = 20;

    private final ReportRepository reports;
    private final ReportTargetResolver targets;
    private final Clock clock;
    private final ArticleAccess articleAccess;

    @Transactional
    public ReportResponse create(Long reporterId, CreateReportRequest req) {
        String detail = req.detail() == null ? null : req.detail().strip();
        if (detail != null && detail.isEmpty()) detail = null;
        if (req.reason() == ReportReason.ETC && detail == null) throw new CustomException(ReportErrorCode.DETAIL_REQUIRED);

        Long ownerId = targets.ownerOf(req.targetType(), req.targetId())
                .orElseThrow(() -> new CustomException(ReportErrorCode.TARGET_NOT_FOUND));
        // 숨긴 글과 그 글의 댓글은 글쓴이가 아닌 회원에게 지운 글과 같은 404(#633). 중복 신고 확인보다 먼저 본다.
        // 이미 받은 신고는 그대로 남아 관리자가 숨김을 풀지 판단할 때 본다.
        if (targets.articleOf(req.targetType(), req.targetId())
                .filter(articleId -> articleAccess.isHiddenFrom(reporterId, articleId)).isPresent()) {
            throw new CustomException(ReportErrorCode.TARGET_NOT_FOUND);
        }
        if (ownerId.equals(reporterId)) throw new CustomException(ReportErrorCode.CANNOT_REPORT_SELF);

        if (reports.existsByReporterIdAndTargetTypeAndTargetId(reporterId, req.targetType(), req.targetId())) {
            throw new CustomException(ReportErrorCode.DUPLICATE);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (reports.countByReporterIdAndCreatedAtGreaterThanEqual(reporterId, now.minusHours(24)) >= DAILY_LIMIT) {
            throw new CustomException(ReportErrorCode.TOO_MANY);
        }
        try {
            Report saved = reports.saveAndFlush(new Report(reporterId, req.targetType(), req.targetId(), ownerId, req.reason(), detail));
            return ReportResponse.from(saved);
        } catch (DataIntegrityViolationException e) {
            // 동시에 두 번 눌러 유일 키에 걸렸다. 먼저 들어간 신고가 남는다.
            throw new CustomException(ReportErrorCode.DUPLICATE);
        }
    }

    @Transactional(readOnly = true)
    public List<ReportResponse> mine(Long reporterId) {
        return reports.findByReporterIdOrderByIdDesc(reporterId).stream().map(ReportResponse::from).toList();
    }
}
