package com.example.timetoeat.domain.notification.repository;

import com.example.timetoeat.domain.notification.entity.NotificationSetting;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface NotificationSettingRepository extends JpaRepository<NotificationSetting, Long> {

    /** 바꾸기 전에 행을 잠근다. 두 기기가 시작·끝을 따로 바꿔 같은 시각이 되는 일을 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from NotificationSetting s where s.memberId = :memberId")
    Optional<NotificationSetting> findForUpdate(@Param("memberId") Long memberId);
}
