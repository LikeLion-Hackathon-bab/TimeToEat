package com.example.timetoeat.global.ratelimit;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

import java.time.Duration;

/**
 * 회원별로 횟수를 세는 쓰기 동작과 기본 한도. 짧은 창(burst)과 24시간 창(daily) 두 개를 같이 본다.
 * 한도는 app.action-limit.limits.&lt;이름&gt; 으로 바꿀 수 있다(ActionLimitProperties).
 */
@Getter
@RequiredArgsConstructor
public enum ActionType implements BaseError {
    /** 글쓰기와 사진 바꾸기. 둘 다 음식 인식 작업을 하나씩 만든다. */
    ARTICLE_WRITE("ARTICLE_TOO_MANY", "글을 너무 자주 올렸습니다. 잠시 뒤에 다시 시도해 주세요.",
            10, Duration.ofMinutes(10), 30),
    /** 댓글·답글. 글쓴이에게 알림이 간다. */
    COMMENT("COMMENT_TOO_MANY", "댓글을 너무 자주 달았습니다. 잠시 뒤에 다시 시도해 주세요.",
            20, Duration.ofMinutes(1), 300),
    /** AI 메뉴 다시 추천(refresh=true). 캐시를 건너뛰고 추천 서버를 부른다. */
    RECO_REFRESH("RECOMMENDATION_REFRESH_TOO_MANY", "다시 추천을 너무 자주 눌렀습니다. 잠시 뒤에 다시 시도해 주세요.",
            10, Duration.ofMinutes(1), 100),
    /** 추천(초대) 코드 만들기. 하루 한도만 의미가 있어 짧은 창도 24시간·20개로 둔다. */
    REFERRAL_CODE("REFERRAL_CODE_TOO_MANY", "초대 코드를 너무 많이 만들었습니다. 내일 다시 시도해 주세요.",
            20, Duration.ofHours(24), 20);

    private final String code;
    private final String message;
    private final int burst;
    private final Duration burstWindow;
    private final int daily;

    @Override
    public HttpStatus getHttpStatus() {
        return HttpStatus.TOO_MANY_REQUESTS;
    }
}
