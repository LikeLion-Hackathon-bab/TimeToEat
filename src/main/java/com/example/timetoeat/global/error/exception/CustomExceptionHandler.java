package com.example.timetoeat.global.error.exception;

import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.global.error.GlobalErrorCode;
import tools.jackson.databind.exc.InvalidFormatException;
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

    /** 정지 회원의 refresh: 403 MEMBER_SUSPENDED 에 이의 제기 화면용 토큰을 담는다. */
    @ExceptionHandler(com.example.timetoeat.global.auth.jwt.JwtService.SuspendedMemberException.class)
    public ResponseEntity<ApiResponse<java.util.Map<String, String>>> handleSuspended(
            com.example.timetoeat.global.auth.jwt.JwtService.SuspendedMemberException e) {
        log.warn("customException : {} (refresh)", e.getBaseError().getCode());
        return ResponseEntity
                .status(e.getBaseError().getHttpStatus())
                .header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-store")
                .body(ApiResponse.failWithData(e.getBaseError(), java.util.Map.of("appealToken", e.getAppealToken())));
    }

    /** 회원별 쓰기 한도(ActionLimiter)를 넘었다. 429 + Retry-After(초). 본문은 다른 오류와 같은 {code, message}. */
    @ExceptionHandler(com.example.timetoeat.global.ratelimit.ActionLimitExceededException.class)
    public ResponseEntity<ApiResponse> handleActionLimit(com.example.timetoeat.global.ratelimit.ActionLimitExceededException e) {
        return ResponseEntity
                .status(e.getBaseError().getHttpStatus())
                .header(org.springframework.http.HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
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
        // 길이를 모르는(chunked) 본문이 상한을 넘으면 읽기 실패로 감싸여 온다. 이때는 400 이 아니라 413(SB-1)
        if (e instanceof HttpMessageNotReadableException && bodyTooLarge(e)) {
            log.warn("Request body too large : {}", e.getMessage());
            return ResponseEntity.status(GlobalErrorCode.PAYLOAD_TOO_LARGE.getHttpStatus())
                    .body(ApiResponse.fail(GlobalErrorCode.PAYLOAD_TOO_LARGE));
        }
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
        if (status.is5xxServerError()) {
            // 대기실 준비 실패(503) 같은 서버 쪽 실패는 원인이 로그에 남아야 한다. 원인 예외가 있으면 그 한 줄을 남긴다.
            Throwable cause = error.getCause();
            log.error("responseStatus {} : {} cause={}", status.value(), message,
                    cause == null ? "-" : cause.getClass().getSimpleName() + ": " + cause.getMessage());
        }
        var builder = ResponseEntity.status(status);
        if (status.value() == 503) {
            builder.header(org.springframework.http.HttpHeaders.RETRY_AFTER, "2");
        }
        return builder.body(ApiResponse.builder()
                .code("HTTP_" + status.value()).message(message).build());
    }

    /**
     * 동시 요청이 유일 키·외래 키에 걸렸거나(예: 같은 요청 두 번), 읽은 뒤 다른 요청이 행을 바꾼 경우는 409(이전 500, #401).
     * 응답·로그에 DB 문구를 그대로 쓰지 않는다. "Duplicate entry 'x@y'" 처럼 값이 들어 있다. 로그에는 제약 이름만 남긴다.
     * 길이 초과·NOT NULL 같은 나머지 위반은 입력 검증 누락이나 코드 버그라 409 로 덮지 않고 500 + 스택으로 남긴다.
     */
    @ExceptionHandler({org.springframework.dao.DataIntegrityViolationException.class,
            org.springframework.dao.OptimisticLockingFailureException.class})
    public ResponseEntity<ApiResponse<Object>> handleConflict(Exception e) {
        if (e instanceof org.springframework.dao.DataIntegrityViolationException && !isRaceConflict(e)) {
            log.error("Data integrity violation {} : {}", e.getClass().getSimpleName(), constraintOf(e), e);
            return ResponseEntity.status(GlobalErrorCode.INTERNAL_SERVER_ERROR.getHttpStatus())
                    .body(ApiResponse.fail(GlobalErrorCode.INTERNAL_SERVER_ERROR));
        }
        log.warn("Conflict {} : {}", e.getClass().getSimpleName(), constraintOf(e));
        return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                .body(ApiResponse.builder().code("HTTP_409").message(defaultMessage(409)).build());
    }

    /** MySQL 1062 유일 키 중복, 1451·1452 외래 키(같이 지운 부모·자식). 동시 요청에서 생기는 충돌만 409 로 본다. */
    private static boolean isRaceConflict(Throwable e) {
        if (e instanceof org.springframework.dao.DuplicateKeyException) return true;
        Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e);
        if (!(root instanceof java.sql.SQLException sql)) return false;
        int code = sql.getErrorCode();
        return code == 1062 || code == 1451 || code == 1452;
    }

    /**
     * 행 잠금 대기 초과(1205)·교착(1213)은 잠시 뒤 다시 하면 되는 일이라 503 + Retry-After(이전 500, #401).
     * 클라이언트 입력 문제가 아니라 서버 쪽 혼잡이므로 ERROR 한 줄(스택 없음).
     */
    @ExceptionHandler({org.springframework.dao.PessimisticLockingFailureException.class,
            jakarta.persistence.PessimisticLockException.class,
            jakarta.persistence.LockTimeoutException.class,
            org.springframework.dao.QueryTimeoutException.class})
    public ResponseEntity<ApiResponse<Object>> handleLockBusy(Exception e) {
        log.error("Lock unavailable {} : {}", e.getClass().getSimpleName(), rootSummary(e));
        return unavailable(LOCK_RETRY_AFTER_SECONDS);
    }

    /**
     * Redis 에 붙지 못하거나 응답이 늦으면 503 + Retry-After(이전 500, #401).
     * Redisson 예외 전체(Lua 오류·WRONGTYPE 등 코드 버그 포함)가 아니라 연결 실패·시간 초과만 잡는다.
     */
    @ExceptionHandler({org.springframework.data.redis.RedisConnectionFailureException.class,
            org.redisson.client.RedisConnectionException.class,
            org.redisson.client.RedisTimeoutException.class})
    public ResponseEntity<ApiResponse<Object>> handleRedisDown(Exception e) {
        log.error("Redis unavailable {} : {}", e.getClass().getSimpleName(), rootSummary(e));
        return unavailable(REDIS_RETRY_AFTER_SECONDS);
    }

    /**
     * 연결 풀에서 DB 연결을 제때 못 받았거나(풀 대기 초과) DB 연결이 끊긴 경우 503 + Retry-After.
     * 이전에는 500 으로 나가 화면이 "알 수 없는 오류"를 보였다. 잠깐 뒤 다시 하면 되는 일이다.
     */
    @ExceptionHandler({org.springframework.transaction.CannotCreateTransactionException.class,
            org.springframework.dao.DataAccessResourceFailureException.class})
    public ResponseEntity<ApiResponse<Object>> handleDbUnavailable(Exception e) {
        log.error("DB unavailable {} : {}", e.getClass().getSimpleName(), rootSummary(e));
        return unavailable(DB_RETRY_AFTER_SECONDS);
    }

    /** 풀에 연결이 돌아오거나 DB 가 다시 붙는 시간. */
    static final int DB_RETRY_AFTER_SECONDS = 2;

    /** 잠금 경합은 곧 풀린다. */
    static final int LOCK_RETRY_AFTER_SECONDS = 1;
    /** Redis 재접속(Redisson 재연결 주기)을 기다린다. */
    static final int REDIS_RETRY_AFTER_SECONDS = 5;

    private static ResponseEntity<ApiResponse<Object>> unavailable(int retryAfterSeconds) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                .header(org.springframework.http.HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
                .body(ApiResponse.builder().code("HTTP_503").message(defaultMessage(503)).build());
    }

    /** 원인 사슬에서 제약 이름만 찾는다. 없으면 가장 안쪽 예외의 종류와 SQL 오류 번호. */
    private static String constraintOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve && cve.getConstraintName() != null) {
                return "constraint=" + cve.getConstraintName();
            }
            if (t.getCause() == t) break;
        }
        Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e);
        return root instanceof java.sql.SQLException sql
                ? root.getClass().getSimpleName() + " errorCode=" + sql.getErrorCode()
                : root.getClass().getSimpleName();
    }

    /** 가장 안쪽 예외의 종류와 SQL 오류 번호. 문구는 남기지 않는다(Redisson 시간 초과 문구에는 키·값이 들어 있다). */
    private static String rootSummary(Throwable e) {
        Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e);
        String code = root instanceof java.sql.SQLException sql ? " errorCode=" + sql.getErrorCode() : "";
        return root.getClass().getSimpleName() + code;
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
                    .message(defaultMessage(er.getStatusCode().value()))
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

    private static boolean bodyTooLarge(Throwable e) {
        for (Throwable t = e; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof com.example.timetoeat.global.config.RequestBodyLimitFilter.BodyTooLargeException) return true;
            if (t instanceof tools.jackson.core.exc.StreamConstraintsException) return true;
        }
        return false;
    }
}
