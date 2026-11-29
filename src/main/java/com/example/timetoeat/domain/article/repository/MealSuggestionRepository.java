package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.MealSuggestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MealSuggestionRepository extends JpaRepository<MealSuggestion, Long> {

    Optional<MealSuggestion> findByArticle_Id(Long articleId);
}
