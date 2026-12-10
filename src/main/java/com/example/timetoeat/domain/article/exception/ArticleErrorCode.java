package com.example.timetoeat.domain.article.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@RequiredArgsConstructor
public enum ArticleErrorCode implements BaseError {

    ARTICLE_NOT_FOUND(HttpStatus.NOT_FOUND, "게시글을 찾을 수 없습니다."),
    // 글쓴이에게만 쓴다. 상태는 404 그대로라 이 코드를 모르는 앱은 없는 글로 보여 준다.
    ARTICLE_HIDDEN(HttpStatus.NOT_FOUND, "운영정책에 따라 숨겨진 글입니다."),
    TAG_NOT_FRIEND(HttpStatus.BAD_REQUEST, "친구만 태그할 수 있습니다."),
    TAG_NOT_FOUND(HttpStatus.NOT_FOUND, "태그를 찾을 수 없습니다."),
    TAG_CLOSED(HttpStatus.CONFLICT, "이미 끝난 태그예요."),
    TAG_ALREADY_ACCEPTED(HttpStatus.CONFLICT, "이미 수락한 태그예요. 태그를 풀려면 태그 해제를 눌러 주세요."),
    TAG_NO_LONGER_FRIEND(HttpStatus.CONFLICT, "친구가 아니어서 태그를 수락할 수 없어요."),
    CANNOT_HIDE_OWN_ARTICLE(HttpStatus.BAD_REQUEST, "내 글은 숨길 수 없습니다."),
    TAG_NOT_ALLOWED_PRIVATE(HttpStatus.BAD_REQUEST, "나만 보기 글에는 친구를 태그할 수 없습니다."),
    NOT_OWNED_IMAGE(HttpStatus.FORBIDDEN, "작성자의 이미지가 아닙니다."),
    INVALID_IMAGE_URL(HttpStatus.BAD_REQUEST, "허용하지 않는 사진 주소입니다."),
    COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "댓글을 찾을 수 없습니다."),
    PARENT_COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "부모 댓글을 찾을 수 없습니다."),
    PARENT_COMMENT_NOT_IN_ARTICLE(HttpStatus.FORBIDDEN, "부모 댓글이 해당 게시글에 속하지 않습니다."),
    // 같은 Idempotency-Key 를 다른 글·다른 부모 댓글에 다시 썼다. 앱은 키를 버리고 새 키로 보내면 된다.
    COMMENT_IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT, "다른 댓글에 쓴 요청 값입니다. 화면을 새로 고친 뒤 다시 시도해 주세요."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    NO_PERMISSION(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    INVALID_MEAL_CANDIDATE(HttpStatus.BAD_REQUEST, "고를 수 없는 메뉴입니다."),
    INVALID_CUSTOM_MENU_NAME(HttpStatus.BAD_REQUEST, "메뉴 이름은 20자 안에서 글자와 숫자로 적어 주세요."),
    MEAL_SUGGESTION_CONFLICT(HttpStatus.CONFLICT, "다른 곳에서 먼저 메뉴를 바꿨습니다."),
    MEAL_EXTRA_NO_MAIN(HttpStatus.CONFLICT, "대표 메뉴를 먼저 정해 주세요."),
    MEAL_EXTRA_SAME_AS_MAIN(HttpStatus.BAD_REQUEST, "대표 메뉴는 같이 먹은 메뉴로 넣을 수 없습니다."),
    ARTICLE_EDIT_CONFLICT(HttpStatus.CONFLICT, "다른 곳에서 먼저 글을 고쳤어요. 새로 불러온 뒤 다시 고쳐 주세요."),
    ARTICLE_EDIT_WINDOW_CLOSED(HttpStatus.BAD_REQUEST, "사진과 끼니는 올린 뒤 24시간 안에만 바꿀 수 있어요."),
    TAG_REFUSED(HttpStatus.CONFLICT, "태그를 거절했거나 스스로 푼 친구는 다시 태그할 수 없어요.");

    private final HttpStatus status;
    private final String message;

    @Override
    public String getCode() {

        return name();
    }

    @Override
    public HttpStatus getHttpStatus() {

        return status;
    }

    @Override
    public String getMessage() {

        return message;
    }
}
