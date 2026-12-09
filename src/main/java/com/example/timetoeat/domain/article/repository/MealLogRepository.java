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

    // 글쓴이가 "다 아니에요"를 고르거나 사진을 바꾸면 이 글의 기록(글쓴이·태그된 사용자)을 모두 지운다.
    // DELETE 한 문장(#648). 이름으로 만든 삭제는 행을 읽고 한 행씩 지워 태그 수만큼 SQL 이 늘었다.
    // 부르는 쪽이 이미 잡아 둔 엔티티(후보 행 등)를 이어서 바꾸므로 영속성 문맥은 비우지 않는다(flush 만).
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("delete from MealLog m where m.article.id = :articleId")
    int deleteByArticle_Id(@Param("articleId") Long articleId);

    // 글쓴이가 끼니를 바꾸면 이 글로 남은 기록(글쓴이·태그된 사용자)의 식사 시각을 같이 바꾼다.
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MealLog m set m.tsUtc = :tsUtc where m.article.id = :articleId")
    int updateTsByArticleId(@Param("articleId") Long articleId, @Param("tsUtc") Instant tsUtc);

    // 최근 3일 먹은 메뉴 제외용. 확인 안 된 추정 기록도 쓴다(틀려도 메뉴 하나가 잠깐 빠질 뿐이다)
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
     * 최근에 메뉴별로 먹은 회원 수(나 빼고). 개인 추천 이유 "최근 2주 N명이 먹은 메뉴"에 쓴다.
     * 사실만 이유로 쓰므로 글쓴이가 확인한 기록(신뢰도 1.0)만 센다. 사진 인식 추정만 있는 기록은 뺀다(#522).
     * 결과 행: [code(String), 회원 수(Long)]
     */
    default List<Object[]> countEatersSince(Long memberId, Instant since) {
        return countEatersSince(memberId, since, MealLog.CONFIRMED_CONFIDENCE);
    }

    @Query("select m.code, count(distinct m.member.id) from MealLog m "
            + "where m.tsUtc >= :since and m.member.id <> :memberId and m.confidence >= :minConfidence group by m.code")
    List<Object[]> countEatersSince(@Param("memberId") Long memberId, @Param("since") Instant since,
                                    @Param("minConfidence") double minConfidence);
}
