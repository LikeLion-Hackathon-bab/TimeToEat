package com.example.timetoeat.global.error.exception;

import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.crossstore.ChangeSetPersister;
import org.springframework.expression.spel.SpelEvaluationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Slf4j
@RestControllerAdvice
public class CustomExceptionHandler {
    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ApiResponse> handleBusinessException(CustomException e) {
        // 4xx 는 클라이언트 입력·인증 상태에 따른 정상 응답이라 스택 없이 WARN. 5xx 만 ERROR + 스택.
        if (e.getBaseError().getHttpStatus().is5xxServerError()) {
            log.error("customException : {}", e.getBaseError().getMessage(), e);
        } else {
            log.warn("customException : {} ({})", e.getBaseError().getCode(), e.getMessage());
        }
        return ResponseEntity
                .status(e.getBaseError().getHttpStatus())
                .body(ApiResponse.fail(e.getBaseError()));
    }

    @ExceptionHandler({
            MethodArgumentTypeMismatchException.class,
            IllegalArgumentException.class,
            HttpMessageNotReadableException.class,
            InvalidFormatException.class,
            ServletRequestBindingException.class
    })
    public ResponseEntity<ApiResponse> handleBadRequestException(Exception e) {
        // 잘못된 입력은 서버 장애가 아니라서 스택 없이 WARN
        log.warn("BadRequest : {}", e.getMessage());
        return ResponseEntity
                .status(GlobalErrorCode.BAD_REQUEST.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.BAD_REQUEST));
    }

    /**
     * 경로·쿼리 값 검증 실패는 400. 클래스에 @Validated 가 붙은 컨트롤러는 ConstraintViolationException,
     * 붙지 않은 컨트롤러는 HandlerMethodValidationException 을 던진다. 이전에는 앞의 것이 500이었다.
     */
    @ExceptionHandler({jakarta.validation.ConstraintViolationException.class,
            org.springframework.web.method.annotation.HandlerMethodValidationException.class})
    public ResponseEntity<ApiResponse<Object>> handleParameterValidation(Exception e) {
        log.warn("Parameter validation failed: {}", e.getMessage());
        return ResponseEntity
                .status(GlobalErrorCode.BAD_REQUEST.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.BAD_REQUEST));
    }

    @ExceptionHandler({ChangeSetPersister.NotFoundException.class, jakarta.persistence.EntityNotFoundException.class})
    public ResponseEntity<ApiResponse> handleNotFoundException(Exception e) {
        // 예외 문구에 내부 ID 가 들어 있을 수 있어 응답에는 공통 문구만 쓴다
        log.warn("NotFoundException : {}", e.getMessage());
        return ResponseEntity
                .status(GlobalErrorCode.NOT_FOUND.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.NOT_FOUND));
    }

    // --- [추가] JSON 직렬화 에러를 위한 전용 핸들러 ---
    @ExceptionHandler(HttpMessageNotWritableException.class)
    public ResponseEntity<ApiResponse<Object>> handleSerializationException(HttpMessageNotWritableException e) {
        // 이 로그가 찍힌다면, 100% JSON 변환 문제입니다.
        log.error("JSON 직렬화 에러 발생 (Response Body 생성 실패): {}", e.getMessage(), e);

        return ResponseEntity
                .status(GlobalErrorCode.INTERNAL_SERVER_ERROR.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.INTERNAL_SERVER_ERROR, "서버가 응답을 생성하는데 실패했습니다."));
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Object>> handleStatus(org.springframework.web.server.ResponseStatusException error) {
        var status = error.getStatusCode();
        // 이유 없이 던진 곳(예: NOT_FOUND)은 영어 상태 문구("Not Found") 대신 한국어 기본 문구를 쓴다(#242).
        String message = error.getReason() != null && !error.getReason().isBlank()
                ? error.getReason() : defaultMessage(status.value());
        return ResponseEntity.status(status).body(ApiResponse.builder()
                .code("HTTP_" + status.value()).message(message).build());
    }

    /** 없는 경로(정적 리소스 탐색 실패 포함)는 404. 이전에는 아래 Exception 처리로 500이었다. */
    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.servlet.NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Object>> handleNoRoute(Exception e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                .body(ApiResponse.builder().code("HTTP_404").message("요청한 경로를 찾을 수 없습니다.").build());
    }

    /** 컨트롤러가 직접 던진 권한 거부(예: X-AI-KEY 불일치)는 403(이전 500). */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Object>> handleDenied(org.springframework.security.access.AccessDeniedException e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                .body(ApiResponse.builder().code("HTTP_403").message("접근 권한이 없습니다.").build());
    }

    /** 지원하지 않는 Content-Type 은 415(이전 500, #242). */
    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMediaType(org.springframework.web.HttpMediaTypeNotSupportedException e) {
        log.warn("Unsupported media type : {}", e.getMessage());
        return ResponseEntity.status(GlobalErrorCode.NOT_SUPPORTED_MEDIA_TYPE.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.NOT_SUPPORTED_MEDIA_TYPE));
    }

    /** multipart 요청에 필요한 조각이 없으면 400(이전 500, #242). */
    @ExceptionHandler(org.springframework.web.multipart.support.MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingPart(org.springframework.web.multipart.support.MissingServletRequestPartException e) {
        log.warn("Missing request part : {}", e.getMessage());
        return ResponseEntity.status(GlobalErrorCode.BAD_REQUEST.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.BAD_REQUEST));
    }

    /** 지원하지 않는 메서드는 405(이전 500). */
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMethod(org.springframework.web.HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.builder().code("HTTP_405").message("지원하지 않는 요청 방식입니다.").build());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse> handleException(Exception e) {
        // Spring MVC 표준 예외(ErrorResponse)는 자기 상태 코드를 안다. 위에서 따로 잡지 않은 4xx 도 500 으로 바꾸지 않는다.
        if (e instanceof org.springframework.web.ErrorResponse er && er.getStatusCode().is4xxClientError()) {
            log.warn("Client error {} : {}", er.getStatusCode().value(), e.getMessage());
            return ResponseEntity.status(er.getStatusCode()).body(ApiResponse.builder()
                    .code("HTTP_" + er.getStatusCode().value())
                    .message(org.springframework.http.HttpStatus.valueOf(er.getStatusCode().value()).getReasonPhrase())
                    .build());
        }
        log.error("Exception : {}", e.getMessage(), e);
        return ResponseEntity
                .status(GlobalErrorCode.INTERNAL_SERVER_ERROR.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.INTERNAL_SERVER_ERROR));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleValidationException(MethodArgumentNotValidException ex) {
        // 모든 필드 오류 메시지를 하나의 문자열로 묶기
        // 화면에 그대로 보이는 문구라 필드 이름은 빼고, 직접 적은 한국어 문구 중 첫 번째만 쓴다(#242).
        // 직접 적지 않은 기본 문구(영어일 수 있음)는 "잘못된 요청입니다."로 바꾼다. 필드 정보는 로그에 남긴다.
        String message = ex.getBindingResult()
                .getAllErrors()
                .stream()
                .map(org.springframework.context.MessageSourceResolvable::getDefaultMessage)
                .filter(CustomExceptionHandler::isUserMessage)
                .findFirst()
                .orElse(GlobalErrorCode.BAD_REQUEST.getMessage());

        log.warn("Validation failed: {}", ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage()).toList());

        return ResponseEntity
                .status(GlobalErrorCode.BAD_REQUEST.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.BAD_REQUEST, message));
    }

    @ExceptionHandler(SpelEvaluationException.class)
    public ResponseEntity<ApiResponse> handleSpel(SpelEvaluationException ex) {
        log.warn("Invalid principal (SpEL): {}", ex.getMessage());
        return ResponseEntity
                .status(GlobalErrorCode.UNAUTHORIZED.getHttpStatus())
                .body(ApiResponse.fail(GlobalErrorCode.UNAUTHORIZED, "잘못된 사용자 정보입니다."));
    }

    /** 상태 코드별 한국어 기본 문구. ResponseStatusException 에 이유가 없을 때 쓴다. */
    static String defaultMessage(int status) {
        return switch (status) {
            case 400 -> GlobalErrorCode.BAD_REQUEST.getMessage();
            case 401 -> GlobalErrorCode.UNAUTHORIZED.getMessage();
            case 403 -> GlobalErrorCode.INVALID_PERMISSION.getMessage();
            case 404 -> GlobalErrorCode.NOT_FOUND.getMessage();
            case 405 -> GlobalErrorCode.NOT_SUPPORTED_METHOD.getMessage();
            case 409 -> "지금은 처리할 수 없는 요청입니다. 화면을 새로 고친 뒤 다시 시도해 주세요."; // "이미"를 넣지 않는다(Client 는 409+"이미"를 이미 참여로 본다)
            case 415 -> GlobalErrorCode.NOT_SUPPORTED_MEDIA_TYPE.getMessage();
            case 429 -> "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.";
            case 503 -> "잠시 후 다시 시도해 주세요.";
            default -> status >= 500 ? GlobalErrorCode.INTERNAL_SERVER_ERROR.getMessage()
                    : GlobalErrorCode.BAD_REQUEST.getMessage();
        };
    }

    /** 사람이 직접 적은 한국어 문구만 화면에 보낸다. Bean Validation 기본 문구는 JVM 언어에 따라 영어로 나온다. */
    static boolean isUserMessage(String message) {
        return message != null && !message.isBlank() && message.codePoints().anyMatch(c -> c >= 0xAC00 && c <= 0xD7A3);
    }
}
