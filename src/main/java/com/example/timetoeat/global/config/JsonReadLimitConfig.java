package com.example.timetoeat.global.config;

import org.springframework.boot.jackson.autoconfigure.JsonFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadConstraints;

/**
 * JSON 읽기 상한. Jackson 3 기본값은 문서 길이 무제한, 문자열 1억 자라 본문 하나로 수백 MB 를 만들 수 있었다(SB-1).
 * 요청 본문은 RequestBodyLimitFilter 가 먼저 1 MiB 로 자른다. 이 값은 그 밖의 길(Rabbit 메시지 등)까지 막는 두 번째 줄이다.
 * 앱이 읽는 가장 큰 JSON 은 메뉴 프로필(약 21 KB)이다.
 */
@Configuration
public class JsonReadLimitConfig {
    /** 문서 하나의 최대 길이(바이트 또는 문자). */
    public static final long MAX_DOCUMENT_LENGTH = 2L * 1024 * 1024;
    /** 문자열 값 하나의 최대 길이(문자). */
    public static final int MAX_STRING_LENGTH = 1024 * 1024;

    @Bean
    JsonFactoryBuilderCustomizer jsonReadLimits() {
        return builder -> builder.streamReadConstraints(StreamReadConstraints.builder()
                .maxDocumentLength(MAX_DOCUMENT_LENGTH)
                .maxStringLength(MAX_STRING_LENGTH)
                .build());
    }
}
