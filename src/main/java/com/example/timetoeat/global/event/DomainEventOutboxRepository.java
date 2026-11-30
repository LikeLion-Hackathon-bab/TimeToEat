package com.example.timetoeat.global.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface DomainEventOutboxRepository extends JpaRepository<DomainEventOutbox, Long> {

    /** 오래된 것부터 다시 보낸다. afterId 보다 큰 id 만 읽어, 건너뛴 실패 행을 같은 차례에 다시 읽지 않는다. */
    List<DomainEventOutbox> findTop100ByIdGreaterThanOrderByIdAsc(long afterId);

    @Transactional
    @Modifying
    @Query("delete from DomainEventOutbox o where o.id = :id")
    int deleteSent(@Param("id") Long id);

    @Transactional
    @Modifying
    @Query("update DomainEventOutbox o set o.attempts = o.attempts + 1, o.lastError = :error where o.id = :id")
    int recordFailure(@Param("id") Long id, @Param("error") String error);
}
