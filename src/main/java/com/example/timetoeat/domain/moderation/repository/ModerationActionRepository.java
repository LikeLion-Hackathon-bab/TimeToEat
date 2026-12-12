package com.example.timetoeat.domain.moderation.repository;

import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ModerationActionRepository extends JpaRepository<ModerationAction, Long> {
    List<ModerationAction> findByTargetTypeAndTargetIdOrderByIdDesc(ReportTargetType targetType, Long targetId);

    Page<ModerationAction> findAllByOrderByIdDesc(Pageable pageable);

    /** 회원의 가장 최근 정지 기록. 이의 제기는 이 정지에 묶인다. */
    java.util.Optional<ModerationAction> findFirstByTargetTypeAndTargetIdAndActionOrderByIdDesc(
            ReportTargetType targetType, Long targetId, com.example.timetoeat.domain.moderation.entity.ModerationActionType action);
}
