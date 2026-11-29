package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.MealSuggestion;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface MealSuggestionRepository extends JpaRepository<MealSuggestion, Long> {

    Optional<MealSuggestion> findByArticle_Id(Long articleId);

    /**
     * 같은 글의 추론 저장과 글쓴이의 고르기를 한 줄로 세운다(SELECT ... FOR UPDATE).
     * 트랜잭션의 첫 문장으로 불러야 한다. 그래야 REPEATABLE READ 스냅샷이 잠금을 얻은 뒤에 잡혀
     * 앞선 트랜잭션이 커밋한 meal_log 를 본다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from MealSuggestion s where s.article.id = :articleId")
    Optional<MealSuggestion> lockByArticleId(@Param("articleId") Long articleId);
}
