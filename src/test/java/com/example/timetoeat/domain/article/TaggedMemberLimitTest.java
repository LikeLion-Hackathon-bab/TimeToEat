package com.example.timetoeat.domain.article;

import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 친구는 최대 30명이라 태그도 30명까지만 받는다. 그보다 많으면 400. */
class TaggedMemberLimitTest {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private CreateArticleRequest request(int tags) {
        List<Long> ids = LongStream.rangeClosed(1, tags).boxed().toList();
        return CreateArticleRequest.builder().imageUrl("https://img.example/a.jpg").mealTime(LocalTime.NOON)
                .method(UploadMethod.CAMERA).taggedMemberIds(ids).build();
    }

    @Test
    void thirtyTagsAreAllowed() {
        assertTrue(validator.validate(request(CreateArticleRequest.MAX_TAGS)).isEmpty());
    }

    @Test
    void moreThanThirtyTagsAreRejected() {
        var violations = validator.validate(request(CreateArticleRequest.MAX_TAGS + 1));
        assertEquals(1, violations.size());
        assertEquals("taggedMemberIds", violations.iterator().next().getPropertyPath().toString());
    }
}
