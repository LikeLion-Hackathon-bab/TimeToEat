package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.Article;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

/** 마이페이지 통계(#357) 집계. 기간은 meal_date 기준, 양끝 포함. */
public interface ArticleStatisticsRepository extends Repository<Article, Long> {

    @Query("select count(a) from Article a where a.author.id = :memberId and a.mealDate between :from and :to")
    long countWritten(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("select count(distinct a.mealDate) from Article a where a.author.id = :memberId and a.mealDate between :from and :to")
    long countWrittenDays(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    // 수락된 태그가 1명 이상 있는 내 글(대기·거절 태그는 함께 먹은 걸로 세지 않음)
    @Query("""
            select count(a) from Article a
            where a.author.id = :memberId and a.mealDate between :from and :to
              and exists (select t.id from ArticleTag t where t.article = a and t.status = com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED)
            """)
    long countWrittenWithTags(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    // 내가 태그를 수락한 남의 글(같은 글은 한 번)
    @Query("""
            select count(distinct t.article.id) from ArticleTag t
            where t.taggedMember.id = :memberId and t.article.author.id <> :memberId
              and t.status = com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED
              and t.article.mealDate between :from and :to
            """)
    long countTaggedByOthers(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    // [시, 글 수]
    @Query("""
            select extract(hour from a.mealTime), count(a) from Article a
            where a.author.id = :memberId and a.mealDate between :from and :to
            group by extract(hour from a.mealTime)
            """)
    List<Object[]> countWrittenByHour(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    // [code, label, 글 수]. 같은 글 같은 코드는 한 번만 센다
    @Query("""
            select m.code, min(m.label), count(distinct m.article.id) from MealLog m
            where m.member.id = :memberId and m.article.mealDate between :from and :to
            group by m.code
            """)
    List<Object[]> countFoods(@Param("memberId") Long memberId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
