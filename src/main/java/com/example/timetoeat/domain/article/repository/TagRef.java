package com.example.timetoeat.domain.article.repository;

/** 태그 id → 글 id·태그된 회원·글쓴이. 태그를 잠그기 전에 권한을 보는 데 쓴다. */
public record TagRef(Long articleId, Long taggedMemberId, Long authorId) {}
