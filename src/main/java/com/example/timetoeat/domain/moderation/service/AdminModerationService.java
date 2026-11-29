package com.example.timetoeat.domain.moderation.service;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleComment;
import com.example.timetoeat.domain.article.repository.ArticleCommentRepository;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.service.MemberStatusGuard;
import com.example.timetoeat.domain.moderation.dto.*;
import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.moderation.entity.ModerationActionType;
import com.example.timetoeat.domain.moderation.exception.ModerationErrorCode;
import com.example.timetoeat.domain.moderation.repository.ModerationActionRepository;
import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.domain.report.repository.ReportRepository;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 최소 관리자: 신고 보기·처리, 회원 정지·해제, 글·댓글 숨김·복구, 감사 기록.
 * 모든 메서드는 먼저 DB 역할로 관리자인지 확인한다({@link AdminGuard}).
 * 신고만으로는 아무 조치도 하지 않는다. 조치는 관리자가 이 서비스로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminModerationService {
    private static final int MAX_PAGE_SIZE = 100;

    private final AdminGuard adminGuard;
    private final ReportRepository reports;
    private final ModerationActionRepository actions;
    private final MemberJpaRepository members;
    private final ArticleRepository articles;
    private final ArticleCommentRepository comments;
    private final MemberStatusGuard statusGuard;
    private final ModerationTargets targets;
    private final Clock clock;

    @Transactional(readOnly = true)
    public void requireAdmin(Long adminId) {
        adminGuard.requireAdmin(adminId);
    }

    @Transactional(readOnly = true)
    public Page<AdminReportItem> listReports(Long adminId, ReportStatus status, int page, int size) {
        adminGuard.requireAdmin(adminId);
        ReportStatus s = status == null ? ReportStatus.RECEIVED : status;
        // 대기 중은 먼저 들어온 것부터(처리 순서), 처리된 것은 최근 처리부터
        Sort sort = s == ReportStatus.RECEIVED ? Sort.by("id").ascending() : Sort.by("resolvedAt").descending().and(Sort.by("id").descending());
        Page<Report> rows = reports.findByStatus(s, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), sort));
        Map<Long, String> names = members.findAllById(rows.map(Report::getTargetMemberId).toSet()).stream()
                .collect(Collectors.toMap(MemberEntity::getId, MemberEntity::getUsername, (a, b) -> a));
        return rows.map(r -> new AdminReportItem(r.getId(), r.getTargetType(), r.getTargetId(), r.getTargetMemberId(),
                names.get(r.getTargetMemberId()), r.getReason(), r.getDetail(), r.getStatus(),
                reports.countByTargetTypeAndTargetId(r.getTargetType(), r.getTargetId()), r.getVersion(),
                r.getCreatedAt(), r.getResolvedAt()));
    }

    @Transactional(readOnly = true)
    public AdminReportDetail reportDetail(Long adminId, Long reportId) {
        adminGuard.requireAdmin(adminId);
        Report r = reports.findById(reportId).orElseThrow(() -> new CustomException(ModerationErrorCode.REPORT_NOT_FOUND));
        return new AdminReportDetail(r.getId(), r.getReporterId(), r.getTargetType(), r.getTargetId(), r.getReason(),
                r.getDetail(), r.getStatus(), r.getVersion(), r.getResolutionNote(), r.getResolvedById(),
                r.getCreatedAt(), r.getResolvedAt(),
                reports.countByTargetTypeAndTargetId(r.getTargetType(), r.getTargetId()),
                targets.preview(r.getTargetType(), r.getTargetId()),
                targets.member(r.getTargetMemberId()).orElse(null),
                actions.findByTargetTypeAndTargetIdOrderByIdDesc(r.getTargetType(), r.getTargetId())
                        .stream().map(AuditLogItem::from).toList());
    }

    /**
     * 신고 처리. 같은 대상에 들어온 다른 대기 신고도 같은 결과로 닫는다.
     * 두 관리자가 동시에 처리하면 신고 행의 @Version 때문에 늦은 쪽이 409를 받고, 그쪽 조치는 모두 되돌려진다.
     */
    public AdminReportDetail resolve(Long adminId, Long reportId, ResolveReportRequest req) {
        adminGuard.requireAdmin(adminId);
        Report report = reports.findById(reportId).orElseThrow(() -> new CustomException(ModerationErrorCode.REPORT_NOT_FOUND));
        if (req.version() != null && !Objects.equals(req.version(), report.getVersion())) {
            throw new CustomException(ModerationErrorCode.REPORT_CONFLICT);
        }
        if (!report.isOpen()) throw new CustomException(ModerationErrorCode.REPORT_ALREADY_RESOLVED);

        String note = clean(req.note());
        LocalDateTime now = LocalDateTime.now(clock);
        ReportStatus result = req.action() == ResolveReportRequest.Action.DISMISS ? ReportStatus.DISMISSED : ReportStatus.ACTIONED;
        if (result == ReportStatus.ACTIONED && note == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);

        // 신고 행을 먼저 바꾸고 바로 flush 해서 동시 처리 충돌을 조치 전에 알아낸다
        report.resolve(result, adminId, note, now);
        try {
            reports.saveAndFlush(report);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new CustomException(ModerationErrorCode.REPORT_CONFLICT);
        }

        switch (req.action()) {
            case DISMISS -> log(adminId, ModerationActionType.REPORT_DISMISS, report.getTargetType(), report.getTargetId(),
                    report.getId(), ReportStatus.RECEIVED.name(), ReportStatus.DISMISSED.name(), note, now);
            case HIDE_CONTENT -> hide(adminId, report.getTargetType(), report.getTargetId(), true, report.getId(), note, now);
            case SUSPEND_MEMBER -> changeStatus(adminId, report.getTargetMemberId(), MemberStatus.SUSPENDED, report.getId(), note, now);
        }

        for (Report other : reports.findByTargetTypeAndTargetIdAndStatusAndIdNot(
                report.getTargetType(), report.getTargetId(), ReportStatus.RECEIVED, report.getId())) {
            other.resolve(result, adminId, "같은 대상 신고 #" + report.getId() + "와 함께 처리", now);
        }
        reports.flush(); // 미리보기는 JDBC로 읽으므로 바뀐 엔티티를 먼저 DB에 쓴다
        return reportDetail(adminId, reportId);
    }

    /** 직접 정지·해제(신고 없이, 또는 이의 제기 뒤 해제). */
    public AdminReportDetail.Member changeMemberStatus(Long adminId, Long memberId, MemberStatusRequest req) {
        adminGuard.requireAdmin(adminId);
        if (req.status() == MemberStatus.WITHDRAWN) throw new CustomException(ModerationErrorCode.INVALID_STATUS);
        String reason = clean(req.reason());
        if (reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        changeStatus(adminId, memberId, req.status(), null, reason, LocalDateTime.now(clock));
        members.flush();
        return targets.member(memberId).orElseThrow();
    }

    /** 직접 숨김·복구. type은 ARTICLE 또는 COMMENT. */
    public AdminReportDetail.TargetPreview changeContent(Long adminId, ReportTargetType type, Long id, ContentStatusRequest req) {
        adminGuard.requireAdmin(adminId);
        String reason = clean(req.reason());
        if (reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        hide(adminId, type, id, req.hidden(), null, reason, LocalDateTime.now(clock));
        articles.flush();
        return targets.preview(type, id);
    }

    @Transactional(readOnly = true)
    public Page<AuditLogItem> auditLogs(Long adminId, int page, int size) {
        adminGuard.requireAdmin(adminId);
        return actions.findAllByOrderByIdDesc(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)))
                .map(AuditLogItem::from);
    }

    private void hide(Long adminId, ReportTargetType type, Long id, boolean hidden, Long reportId, String reason, LocalDateTime now) {
        String before;
        switch (type) {
            case ARTICLE -> {
                Article a = articles.findById(id).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
                before = a.isHidden() ? "HIDDEN" : "VISIBLE";
                a.setHidden(hidden, now);
            }
            case COMMENT -> {
                ArticleComment c = comments.findById(id).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
                before = c.isHidden() ? "HIDDEN" : "VISIBLE";
                c.setHidden(hidden, now);
            }
            default -> throw new CustomException(ModerationErrorCode.ACTION_NOT_ALLOWED);
        }
        log(adminId, hidden ? ModerationActionType.CONTENT_HIDE : ModerationActionType.CONTENT_RESTORE, type, id, reportId,
                before, hidden ? "HIDDEN" : "VISIBLE", reason, now);
    }

    private void changeStatus(Long adminId, Long memberId, MemberStatus next, Long reportId, String reason, LocalDateTime now) {
        MemberEntity m = members.findById(memberId).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
        if (m.getRole() == Role.ROLE_ADMIN) throw new CustomException(ModerationErrorCode.CANNOT_SUSPEND_ADMIN);
        MemberStatus before = m.getStatus() == null ? MemberStatus.ACTIVE : m.getStatus();
        if (before == MemberStatus.WITHDRAWN) throw new CustomException(ModerationErrorCode.MEMBER_WITHDRAWN);
        m.changeStatus(next, now);
        log(adminId, next == MemberStatus.SUSPENDED ? ModerationActionType.MEMBER_SUSPEND : ModerationActionType.MEMBER_ACTIVATE,
                ReportTargetType.MEMBER, memberId, reportId, before.name(), next.name(), reason, now);
        // 커밋 뒤에 상태 기억을 지운다. 커밋 전에 지우면 다른 요청이 옛 상태를 다시 읽어 5초 동안 기억할 수 있다.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { statusGuard.evict(memberId); }
            });
        } else {
            statusGuard.evict(memberId);
        }
    }

    private void log(Long adminId, ModerationActionType type, ReportTargetType targetType, Long targetId, Long reportId,
                     String before, String after, String reason, LocalDateTime now) {
        actions.save(new ModerationAction(adminId, type, targetType, targetId, reportId, before, after, reason, now));
    }

    private static String clean(String s) {
        if (s == null) return null;
        String v = s.strip();
        return v.isEmpty() ? null : v;
    }
}
