package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.entity.TagStatus;

/** 글 태그 하나. status 는 PENDING·ACCEPTED·DECLINED·REMOVED·WITHDRAWN. */
public record ArticleTagResponse(Long tagId, Long articleId, Long memberId, String username,
                                 String profileImageUrl, TagStatus status) {

    public static ArticleTagResponse from(ArticleTag t) {
        var m = t.getTaggedMember();
        return new ArticleTagResponse(t.getId(), t.getArticle().getId(), m.getId(), m.getUsername(),
                m.getProfileImageUrl(), t.getStatus());
    }
}
