package com.example.timetoeat.domain.article.controller;

import com.example.timetoeat.domain.article.dto.request.MealSuggestionChooseRequest;
import com.example.timetoeat.domain.article.dto.response.MealSuggestionResponse;
import com.example.timetoeat.domain.article.service.MealSuggestionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 내 글 사진 인식 후보 보기·고르기. 글쓴이만 쓸 수 있다. */
@Validated
@RestController
@RequestMapping("/api/v1/articles/{articleId}/meal-suggestion")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class MealSuggestionController {

    private final MealSuggestionService mealSuggestionService;

    // 후보가 아직 없으면(인식 중이거나 음식이 안 보임) 204
    @GetMapping
    public ResponseEntity<MealSuggestionResponse> get(
            @PathVariable @Positive Long articleId,
            @AuthenticationPrincipal(expression = "memberId") Long meId
    ) {
        return mealSuggestionService.get(articleId, meId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    // {"code":"01014004"} 후보 고르기, {"code":null} 다 아니에요
    @PutMapping
    public MealSuggestionResponse choose(
            @PathVariable @Positive Long articleId,
            @Valid @RequestBody MealSuggestionChooseRequest request,
            @AuthenticationPrincipal(expression = "memberId") Long meId
    ) {
        return mealSuggestionService.choose(articleId, meId, request.code());
    }
}
