package com.example.timetoeat.domain.report.repository;

import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface ReportRepository extends JpaRepository<Report, Long> {

    boolean existsByReporterIdAndTargetTypeAndTargetId(Long reporterId, ReportTargetType targetType, Long targetId);

    List<Report> findByReporterIdOrderByIdDesc(Long reporterId);

    long countByReporterIdAndCreatedAtGreaterThanEqual(Long reporterId, LocalDateTime since);
}
