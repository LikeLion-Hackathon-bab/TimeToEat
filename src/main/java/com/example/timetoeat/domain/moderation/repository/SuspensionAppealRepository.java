package com.example.timetoeat.domain.moderation.repository;

import com.example.timetoeat.domain.moderation.entity.AppealStatus;
import com.example.timetoeat.domain.moderation.entity.SuspensionAppeal;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SuspensionAppealRepository extends JpaRepository<SuspensionAppeal, Long> {
    Optional<SuspensionAppeal> findByMemberIdAndSuspensionRef(Long memberId, Long suspensionRef);

    Page<SuspensionAppeal> findByStatus(AppealStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SuspensionAppeal a where a.id = :id")
    Optional<SuspensionAppeal> findByIdForUpdate(@Param("id") Long id);
}
