package com.example.timetoeat.global.common;

import com.example.timetoeat.global.error.BaseError;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Getter;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Builder
public class ApiResponse<T> {
    private String code;
    private String message;
    private T data;

    @Builder
    private ApiResponse(String code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    private final static String SUCCESS_CODE = "OK";

    public static ApiResponse<Object> success(String message) {
        return ApiResponse.builder()
                .code(SUCCESS_CODE)
                .message(message)
                .build();
    }

    public static <T> ApiResponse<T> success(T data) {
        return ApiResponse.<T>builder()
                .code(SUCCESS_CODE)
                .data(data)
                .build();
    }

    public static <T> ApiResponse<T> success(T data, String message) {
        return ApiResponse.<T>builder()
                .code(SUCCESS_CODE)
                .message(message)
                .data(data)
                .build();
    }

    public static <T> ApiResponse<T> fail(BaseError error) {
        return ApiResponse.<T>builder()
                .code(error.getCode())
                .message(error.getMessage())
                .build();
    }

    /** 실패 응답에 화면이 꼭 필요한 값을 함께 준다(정지 회원의 이의 제기 토큰 등). */
    public static <T> ApiResponse<T> failWithData(BaseError error, T data) {
        return ApiResponse.<T>builder()
                .code(error.getCode())
                .message(error.getMessage())
                .data(data)
                .build();
    }

    public static <T> ApiResponse<T> fail(BaseError error, String message) {
        return ApiResponse.<T>builder()
                .code(error.getCode())
                .message(message)
                .build();
    }

    public static ApiResponse<Void> successMessage(String message) {
        return ApiResponse.<Void>builder()
                .code(SUCCESS_CODE)
                .message(message)
                .build();
    }
}
