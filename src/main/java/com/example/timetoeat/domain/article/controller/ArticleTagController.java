package com.example.timetoeat.domain.article.controller;

import com.example.timetoeat.domain.article.dto.response.ArticleTagResponse;
import com.example.timetoeat.domain.article.service.ArticleTagService;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 글 태그 수락·거절·해제. */
@Validated
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class ArticleTagController {

    private final ArticleTagService tagService;

    // 글의 태그와 상태(보는 사람에 따라 다름)
    @GetMapping("/articles/{articleId}/tags")
    public List<ArticleTagResponse> list(
            @PathVariable @Positive Long articleId,
            @AuthenticationPrincipal(expression = "memberId") Long meId) {
        return tagService.list(articleId, meId);
    }

    // 태그 수락(태그된 사람만)
    @PostMapping("/article-tags/{tagId}/accept")
    public ArticleTagResponse accept(
            @PathVariable @Positive Long tagId,
            @AuthenticationPrincipal(expression = "memberId") Long meId) {
        return tagService.accept(tagId, meId);
    }

    // 태그 거절(태그된 사람만, 대기 중일 때)
    @PostMapping("/article-tags/{tagId}/reject")
    public ArticleTagResponse reject(
            @PathVariable @Positive Long tagId,
            @AuthenticationPrincipal(expression = "memberId") Long meId) {
        return tagService.reject(tagId, meId);
    }

    // 태그 풀기(태그된 사람) 또는 빼기(글쓴이)
    @DeleteMapping("/article-tags/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @PathVariable @Positive Long tagId,
            @AuthenticationPrincipal(expression = "memberId") Long meId) {
        tagService.remove(tagId, meId);
    }
}
