package com.example.timetoeat.domain.plans.meeting;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 공고 작성자 id를 잠그기 전에 읽는다. 작성자를 먼저 잠그려면(회원 → 공고) 공고를 잠그기 전에 id를 알아야 한다.
 *
 * 따로 짧은 트랜잭션에서 읽는다. 부른 쪽 트랜잭션에서 일반 읽기를 하면 MySQL 반복 읽기 스냅숏이 잠금 전에 잡혀,
 * 잠금을 기다리는 사이 커밋된 참여·확정 결과를 그 뒤 읽기가 보지 못한다. 작성자는 바뀌지 않으므로 이 값은 늦어도 맞다.
 */
@Component
@RequiredArgsConstructor
public class PostAuthors {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Long> of(long postId) {
        return jdbc.query("select member_id from post where id = ?", (rs, i) -> rs.getLong(1), postId)
                .stream().findFirst();
    }
}
