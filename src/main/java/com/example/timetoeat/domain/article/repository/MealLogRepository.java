package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.dto.EatenMenu;
import com.example.timetoeat.domain.article.entity.MealLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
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
    // 같이 먹은 메뉴 중 식사(MAIN)도 더한다. 그 글의 기록(meal_log)이 있는 회원만, 시각은 그 기록의 시각. 반찬(SIDE)은 뺀다
    @Query("""
            select m.code from MealLog m where m.member.id = :memberId and m.tsUtc >= :since
            union
            select e.code from MealLog m join MealExtra e on e.article = m.article
            where m.member.id = :memberId and m.tsUtc >= :since
              and e.kind = com.example.timetoeat.domain.article.entity.MealExtraKind.MAIN
            """)
    List<String> findCodesSince(@Param("memberId") Long memberId, @Param("since") Instant since);

    /**
     * 여러 회원이 기간 안에 같이 먹은 메뉴 중 식사(MAIN). 최근 먹은 메뉴(72시간)에 대표 기록과 함께 넣는다.
     * 그 글의 기록(meal_log)이 있는 회원만, 시각은 그 기록의 시각. 대표와 같은 코드는 뺀다(같은 글 같은 코드는 한 번).
     */
    @Query("""
            select new com.example.timetoeat.domain.article.dto.EatenMenu(m.member.id, e.code, e.label, m.tsUtc)
            from MealLog m join MealExtra e on e.article = m.article
            where m.member.id in :memberIds and m.tsUtc between :from and :to
              and e.kind = com.example.timetoeat.domain.article.entity.MealExtraKind.MAIN and e.code <> m.code
            order by m.tsUtc desc
            """)
    List<EatenMenu> findMainExtrasOf(@Param("memberIds") Collection<Long> memberIds,
                                     @Param("from") Instant from, @Param("to") Instant to);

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

    // 같이 먹은 메뉴 중 식사(MAIN)도 센다. 글쓴이가 하나씩 확인해 넣은 것이라 그 글 기록의 신뢰도는 보지 않는다.
    // 한 회원이 대표로도 같이 먹은 메뉴로도 같은 코드를 먹었으면 한 명이다
    @Query("""
            select t.code, count(distinct t.memberId) from (
              select m.code as code, m.member.id as memberId from MealLog m
              where m.tsUtc >= :since and m.member.id <> :memberId and m.confidence >= :minConfidence
              union all
              select e.code as code, m.member.id as memberId from MealLog m join MealExtra e on e.article = m.article
              where m.tsUtc >= :since and m.member.id <> :memberId
                and e.kind = com.example.timetoeat.domain.article.entity.MealExtraKind.MAIN
            ) t group by t.code
            """)
    List<Object[]> countEatersSince(@Param("memberId") Long memberId, @Param("since") Instant since,
                                    @Param("minConfidence") double minConfidence);
}
