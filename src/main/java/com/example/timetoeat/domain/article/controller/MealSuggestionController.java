package com.example.timetoeat.domain.article.controller;

import com.example.timetoeat.domain.article.dto.request.MealSuggestionChooseRequest;
import com.example.timetoeat.domain.article.dto.response.MealSuggestionResponse;
import com.example.timetoeat.domain.article.service.MealSuggestionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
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

    // 인식 기록도 선택도 없는 글(예전 글, 인식 꺼짐, 글을 막 올려 아직 대기 행이 없음)은 204
    @GetMapping
    public ResponseEntity<MealSuggestionResponse> get(
            @PathVariable @Positive Long articleId,
            @AuthenticationPrincipal(expression = "memberId") Long meId
    ) {
        return mealSuggestionService.get(articleId, meId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    // {"code":"01014004","revision":0} 후보나 메뉴 목록에서 고르기, {"customName":"시나몬 와플"} 직접 적기, {"code":null} 다 아니에요
    @PutMapping
    public MealSuggestionResponse choose(
            @PathVariable @Positive Long articleId,
            @Valid @RequestBody MealSuggestionChooseRequest request,
            @AuthenticationPrincipal(expression = "memberId") Long meId
    ) {
        try {
            return mealSuggestionService.choose(articleId, meId, request.code(), request.customName(), request.revision());
        } catch (DataIntegrityViolationException | CannotAcquireLockException firstRowRace) {
            // 후보 행이 없는 예전 글에 두 요청이 동시에 첫 행을 넣었다. MySQL 은 없는 행의 FOR UPDATE 가 간격 잠금이라
            // 유일 키 위반보다 교착(CannotAcquireLockException)으로 끝나는 일이 많다. 이제 행이 있으니 한 번 더 한다
            return mealSuggestionService.choose(articleId, meId, request.code(), request.customName(), request.revision());
        }
    }
}
