package com.example.timetoeat.domain.report.repository;

import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface ReportRepository extends JpaRepository<Report, Long> {

    boolean existsByReporterIdAndTargetTypeAndTargetId(Long reporterId, ReportTargetType targetType, Long targetId);

    List<Report> findByReporterIdOrderByIdDesc(Long reporterId);

    long countByReporterIdAndCreatedAtGreaterThanEqual(Long reporterId, LocalDateTime since);

    // 관리자: 대기 중 신고는 오래된 것부터, 처리된 신고는 최근 것부터 본다(정렬은 Pageable)
    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    long countByTargetTypeAndTargetId(ReportTargetType targetType, Long targetId);

    List<Report> findByTargetTypeAndTargetIdAndStatusAndIdNot(ReportTargetType targetType, Long targetId,
                                                             ReportStatus status, Long id);
}
