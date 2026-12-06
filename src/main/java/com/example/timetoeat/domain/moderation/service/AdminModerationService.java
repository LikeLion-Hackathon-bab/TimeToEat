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
import com.example.timetoeat.domain.notification.event.NotificationEvents.ContentModerated;
import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.domain.report.repository.ReportRepository;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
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
    private final ApplicationEventPublisher events;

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
        // 대상별 신고 수는 종류마다 한 번의 묶음 쿼리로 센다(행마다 세지 않는다)
        Map<String, Long> counts = new HashMap<>();
        rows.stream().collect(Collectors.groupingBy(Report::getTargetType, Collectors.mapping(Report::getTargetId, Collectors.toSet())))
                .forEach((type, ids) -> reports.countByTargets(type, ids)
                        .forEach(row -> counts.put(row[0] + ":" + row[1], ((Number) row[2]).longValue())));
        return rows.map(r -> new AdminReportItem(r.getId(), r.getTargetType(), r.getTargetId(), r.getTargetMemberId(),
                names.get(r.getTargetMemberId()), r.getReason(), r.getDetail(), r.getStatus(),
                counts.getOrDefault(r.getTargetType() + ":" + r.getTargetId(), 1L), r.getVersion(),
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
     * 신고 처리. 같은 대상에 들어온 다른 대기 신고도 같은 결과로 닫고, 닫은 신고마다 감사 기록을 남긴다.
     * 이 신고와 같은 대상의 대기 신고를 기본 키로 id 순서대로 잠근 뒤 처리한다. 두 관리자가 같은 신고든 같은 대상의
     * 다른 신고든 동시에 처리하면 늦은 쪽은 기다렸다가 잠금 뒤 최신 상태를 보고 409를 받는다.
     */
    public AdminReportDetail resolve(Long adminId, Long reportId, ResolveReportRequest req) {
        adminGuard.requireAdmin(adminId);
        String note = clean(req.note());
        if (note == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);

        Object[] target = reports.findTargetById(reportId).stream().findFirst()
                .orElseThrow(() -> new CustomException(ModerationErrorCode.REPORT_NOT_FOUND));
        ReportTargetType type = (ReportTargetType) target[0];
        Long targetId = (Long) target[1];
        try {
            Set<Long> ids = new TreeSet<>(reports.findOpenIdsByTarget(type, targetId));
            ids.add(reportId);
            // 잠금 쿼리는 현재 값을 읽는다(잠금을 기다렸다면 상대가 커밋한 값)
            List<Report> locked = reports.lockByIds(ids);
            Report report = locked.stream().filter(r -> r.getId().equals(reportId)).findFirst()
                    .orElseThrow(() -> new CustomException(ModerationErrorCode.REPORT_NOT_FOUND));
            if (req.version() != null && !Objects.equals(req.version(), report.getVersion())) {
                throw new CustomException(ModerationErrorCode.REPORT_CONFLICT);
            }
            if (!report.isOpen()) throw new CustomException(ModerationErrorCode.REPORT_ALREADY_RESOLVED);

            LocalDateTime now = LocalDateTime.now(clock);
            ReportStatus result = req.action() == ResolveReportRequest.Action.DISMISS ? ReportStatus.DISMISSED : ReportStatus.ACTIONED;
            report.resolve(result, adminId, note, now);

            // 함께 닫는 신고 기록을 먼저 남긴다. 기록은 최신순으로 보이므로 본 조치가 맨 위에 온다.
            String bulkNote = "같은 대상 신고 #" + report.getId() + "와 함께 처리";
            for (Report other : locked) {
                if (other == report || !other.isOpen()) continue;
                other.resolve(result, adminId, bulkNote, now);
                log(adminId, ModerationActionType.REPORT_BULK_CLOSE, type, targetId, other.getId(),
                        ReportStatus.RECEIVED.name(), result.name(), bulkNote, now);
            }
            switch (req.action()) {
                case DISMISS -> log(adminId, ModerationActionType.REPORT_DISMISS, type, targetId,
                        report.getId(), ReportStatus.RECEIVED.name(), ReportStatus.DISMISSED.name(), note, now);
                case HIDE_CONTENT -> hide(adminId, type, targetId, true, report.getId(), report.getReason(), note, now);
                case SUSPEND_MEMBER -> changeStatus(adminId, report.getTargetMemberId(), MemberStatus.SUSPENDED, report.getId(), note, now);
            }
            reports.flush(); // 미리보기는 JDBC로 읽으므로 바뀐 엔티티를 먼저 DB에 쓴다
        } catch (ObjectOptimisticLockingFailureException | PessimisticLockingFailureException e) {
            // 조치 중 flush(숨김·정지 UPDATE 포함)에서 난 잠금 오류도 여기서 409로 바꾼다
            throw new CustomException(ModerationErrorCode.REPORT_CONFLICT);
        }
        return reportDetail(adminId, reportId);
    }

    /** 직접 정지·해제(신고 없이, 또는 이의 제기 뒤 해제). */
    public AdminReportDetail.Member changeMemberStatus(Long adminId, Long memberId, MemberStatusRequest req) {
        adminGuard.requireAdmin(adminId);
        if (req.status() == MemberStatus.WITHDRAWN) throw new CustomException(ModerationErrorCode.INVALID_STATUS);
        String reason = clean(req.reason());
        if (reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        changeStatus(adminId, memberId, req.status(), null, reason, LocalDateTime.now(clock));
        return targets.member(memberId).orElseThrow();
    }

    /** 직접 숨김·복구. type은 ARTICLE 또는 COMMENT. */
    public AdminReportDetail.TargetPreview changeContent(Long adminId, ReportTargetType type, Long id, ContentStatusRequest req) {
        adminGuard.requireAdmin(adminId);
        String reason = clean(req.reason());
        if (reason == null) throw new CustomException(ModerationErrorCode.REASON_REQUIRED);
        hide(adminId, type, id, req.hidden(), null, null, reason, LocalDateTime.now(clock));
        return targets.preview(type, id);
    }

    @Transactional(readOnly = true)
    public Page<AuditLogItem> auditLogs(Long adminId, int page, int size) {
        adminGuard.requireAdmin(adminId);
        return actions.findAllByOrderByIdDesc(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)))
                .map(AuditLogItem::from);
    }

    private void hide(Long adminId, ReportTargetType type, Long id, boolean hidden, Long reportId, ReportReason reportReason,
                      String reason, LocalDateTime now) {
        String before;
        Long authorId;
        Long articleId;
        switch (type) {
            case ARTICLE -> {
                Article a = articles.findByIdForUpdate(id).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
                before = a.isHidden() ? "HIDDEN" : "VISIBLE";
                authorId = a.getAuthor().getId();
                articleId = id;
                // 숨김 칸만 바꾼다. 엔티티 전체를 저장하면 그 사이 늘어난 좋아요·댓글 수를 옛 값으로 덮는다.
                articles.updateHiddenAt(id, hidden ? now : null);
            }
            case COMMENT -> {
                ArticleComment c = comments.findByIdForUpdate(id).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
                before = c.isHidden() ? "HIDDEN" : "VISIBLE";
                authorId = c.getAuthor().getId();
                articleId = c.getArticle().getId();
                comments.updateHiddenAt(id, hidden ? now : null);
            }
            default -> throw new CustomException(ModerationErrorCode.ACTION_NOT_ALLOWED);
        }
        String after = hidden ? "HIDDEN" : "VISIBLE";
        ModerationAction action = log(adminId, hidden ? ModerationActionType.CONTENT_HIDE : ModerationActionType.CONTENT_RESTORE,
                type, id, reportId, before, after, reason, now);
        // 상태가 실제로 바뀐 때만 쓴 사람에게 알린다(E-05). 알림은 커밋 뒤에 만든다(NotificationTriggerListener).
        if (!before.equals(after)) {
            events.publishEvent(new ContentModerated(type == ReportTargetType.COMMENT, id, articleId, authorId, hidden,
                    reportReason, action.getId()));
        }
    }

    private void changeStatus(Long adminId, Long memberId, MemberStatus next, Long reportId, String reason, LocalDateTime now) {
        // 행을 잠그고 읽어 최신 역할·상태로 판단한다. 바꿀 때는 상태 칸만 바꾼다.
        MemberEntity m = members.findByIdForUpdate(memberId).orElseThrow(() -> new CustomException(ModerationErrorCode.TARGET_GONE));
        if (m.getRole() == Role.ROLE_ADMIN) throw new CustomException(ModerationErrorCode.CANNOT_SUSPEND_ADMIN);
        MemberStatus before = m.getStatus() == null ? MemberStatus.ACTIVE : m.getStatus();
        if (before == MemberStatus.WITHDRAWN) throw new CustomException(ModerationErrorCode.MEMBER_WITHDRAWN);
        members.updateStatus(memberId, next, now);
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

    private ModerationAction log(Long adminId, ModerationActionType type, ReportTargetType targetType, Long targetId, Long reportId,
                                 String before, String after, String reason, LocalDateTime now) {
        return actions.save(new ModerationAction(adminId, type, targetType, targetId, reportId, before, after, reason, now));
    }

    private static String clean(String s) {
        if (s == null) return null;
        String v = s.strip();
        return v.isEmpty() ? null : v;
    }
}
