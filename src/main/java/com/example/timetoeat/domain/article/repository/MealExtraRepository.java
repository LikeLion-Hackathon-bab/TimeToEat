package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.MealExtra;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MealExtraRepository extends JpaRepository<MealExtra, Long> {

    List<MealExtra> findByArticle_IdOrderByIdAsc(Long articleId);

    // "다 아니에요"·사진 바꾸기 때 이 글의 같이 먹은 메뉴를 모두 지운다. 부르는 쪽이 잡아 둔 엔티티를 이어서 쓰므로 flush 만 한다
    @Modifying(flushAutomatically = true)
    @Query("delete from MealExtra e where e.article.id = :articleId")
    int deleteByArticleId(@Param("articleId") Long articleId);

    // 대표 메뉴를 같이 먹은 메뉴에 있던 코드로 바꾸면 그 코드는 같이 먹은 메뉴에서 뺀다
    @Modifying(flushAutomatically = true)
    @Query("delete from MealExtra e where e.article.id = :articleId and e.code = :code")
    int deleteByArticleIdAndCode(@Param("articleId") Long articleId, @Param("code") String code);
}
