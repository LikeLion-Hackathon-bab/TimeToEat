package com.example.timetoeat.domain.participation.request;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 승인제 신청의 신청자 id를 잠그기 전에 읽는다. 승인은 신청자 회원 행을 공고보다 먼저 잠근다(회원 → 공고).
 *
 * 따로 짧은 트랜잭션에서 읽는다. 승인 트랜잭션에서 일반 읽기를 먼저 하면 MySQL 반복 읽기 스냅숏이 잠금 전에 잡혀,
 * 잠금을 기다리는 사이 커밋된 참여를 정원 계산에서 놓친다. 신청자는 바뀌지 않으므로 이 값은 늦어도 맞다.
 */
@Component
@RequiredArgsConstructor
public class JoinRequestApplicants {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Long> of(long requestId) {
        return jdbc.query("select member_id from participation_request where id = ?", (rs, i) -> rs.getLong(1), requestId)
                .stream().findFirst();
    }
}
