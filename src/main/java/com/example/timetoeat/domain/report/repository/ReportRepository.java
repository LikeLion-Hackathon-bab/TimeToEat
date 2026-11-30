package com.example.timetoeat.domain.report.repository;

import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ReportRepository extends JpaRepository<Report, Long> {

    boolean existsByReporterIdAndTargetTypeAndTargetId(Long reporterId, ReportTargetType targetType, Long targetId);

    List<Report> findByReporterIdOrderByIdDesc(Long reporterId);

    long countByReporterIdAndCreatedAtGreaterThanEqual(Long reporterId, LocalDateTime since);

    // 관리자: 대기 중 신고는 오래된 것부터, 처리된 신고는 최근 것부터 본다(정렬은 Pageable)
    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    long countByTargetTypeAndTargetId(ReportTargetType targetType, Long targetId);

    /** 처리 전에 대상만 읽는다(엔티티를 미리 올리지 않아 잠금 뒤 최신 값을 읽게 한다). 결과는 [targetType, targetId]. */
    @Query("select r.targetType, r.targetId from Report r where r.id = :id")
    List<Object[]> findTargetById(@Param("id") Long id);

    /** 목록 한 쪽의 대상별 신고 수를 한 번에 센다(idx_report_target). 결과는 [targetType, targetId, count]. */
    @Query("""
            select r.targetType, r.targetId, count(r) from Report r
            where r.targetType = :type and r.targetId in :ids
            group by r.targetType, r.targetId
            """)
    List<Object[]> countByTargets(@Param("type") ReportTargetType type, @Param("ids") Collection<Long> ids);

    /** 같은 대상의 대기 신고 id(잠금 없음). 아래 lockByIds로 기본 키만 잠그기 위해 먼저 읽는다. */
    @Query("""
            select r.id from Report r
            where r.targetType = :type and r.targetId = :id
              and r.status = com.example.timetoeat.domain.report.entity.ReportStatus.RECEIVED
            """)
    List<Long> findOpenIdsByTarget(@Param("type") ReportTargetType type, @Param("id") Long id);

    /**
     * 신고 행을 기본 키로만, id 순서로 쓰기 잠금한다.
     * 보조 색인 범위를 잠그면(status 색인 등) 다른 대상 신고와 새 신고 등록까지 막히고 교착이 생겨서 기본 키로만 잠근다.
     * 잠금 뒤 읽은 값은 최신 커밋 값이므로 상태는 호출한 쪽에서 다시 확인한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Report r where r.id in :ids order by r.id")
    List<Report> lockByIds(@Param("ids") Collection<Long> ids);
}
