package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.MealLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MealLogRepository extends JpaRepository<MealLog, Long> {

    Optional<MealLog> findByArticle_IdAndMember_Id(Long articleId, Long memberId);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MealLog m where m.article.id = :articleId and m.member.id = :memberId")
    int deleteByArticleIdAndMemberId(@Param("articleId") Long articleId, @Param("memberId") Long memberId);

    // 글쓴이가 "다 아니에요"를 고르면 이 글의 기록(글쓴이·태그된 사용자)을 모두 지운다. 행은 몇 개뿐이다.
    void deleteByArticle_Id(Long articleId);

    // 글쓴이가 끼니를 바꾸면 이 글로 남은 기록(글쓴이·태그된 사용자)의 식사 시각을 같이 바꾼다.
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MealLog m set m.tsUtc = :tsUtc where m.article.id = :articleId")
    int updateTsByArticleId(@Param("articleId") Long articleId, @Param("tsUtc") Instant tsUtc);

    @Query("select distinct m.code from MealLog m where m.member.id = :memberId and m.tsUtc >= :since")
    List<String> findCodesSince(@Param("memberId") Long memberId, @Param("since") Instant since);

    List<MealLog> findAllByMember_IdAndTsUtcBetweenOrderByTsUtcDesc(
            Long memberId, Instant from, Instant to
    );

    /** 여러 회원의 기간 안 식사 기록(최근 순). 조율방 참여자 정보를 한 번에 만들 때 쓴다. 색인 (member_id, ts_utc). */
    List<MealLog> findAllByMember_IdInAndTsUtcBetweenOrderByTsUtcDesc(
            java.util.Collection<Long> memberIds, Instant from, Instant to
    );

    /**
     * 최근에 메뉴별로 먹은 회원 수(나 빼고). 개인 추천에서 기록이 없는 새 계정에게 많이 먹는 메뉴를 앞에 둔다.
     * 결과 행: [code(String), 회원 수(Long)]
     */
    @Query("select m.code, count(distinct m.member.id) from MealLog m "
            + "where m.tsUtc >= :since and m.member.id <> :memberId group by m.code")
    List<Object[]> countEatersSince(@Param("memberId") Long memberId, @Param("since") Instant since);
}
