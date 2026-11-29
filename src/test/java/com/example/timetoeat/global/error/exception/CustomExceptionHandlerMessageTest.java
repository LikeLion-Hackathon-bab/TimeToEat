package com.example.timetoeat.global.error.exception;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공통 오류 응답 문구(#242): 영어 상태 문구·필드 이름·내부 ID 가 화면에 나가지 않는다. */
class CustomExceptionHandlerMessageTest {

    record Body(@NotBlank(message = "초대 메시지를 입력해야 합니다.") String message,
                @NotNull Long inviteeId) {
    }

    @RestController
    static class Probe {
        @GetMapping("/no-reason")
        void noReason() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        @GetMapping("/forbidden")
        void forbidden() {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        @GetMapping("/with-reason")
        void withReason() {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 처리된 초대입니다.");
        }

        @GetMapping("/entity")
        void entity() {
            throw new EntityNotFoundException("회원을 찾을 수 없습니다. ID: 42");
        }

        @PostMapping("/valid")
        void valid(@Valid @RequestBody Body body) {
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Probe())
            .setControllerAdvice(new CustomExceptionHandler()).build();

    @Test
    void 이유_없는_상태_예외는_한국어_기본_문구() throws Exception {
        mvc.perform(get("/no-reason")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("HTTP_404"))
                .andExpect(jsonPath("$.message").value("요청한 정보를 찾을 수 없습니다."));
        mvc.perform(get("/forbidden")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("접근 권한이 없습니다."));
    }

    @Test
    void 이유가_있으면_그대로() throws Exception {
        mvc.perform(get("/with-reason")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 처리된 초대입니다."));
    }

    @Test
    void 엔티티_없음은_404이고_내부_ID를_숨긴다() throws Exception {
        mvc.perform(get("/entity")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REQUEST_005"))
                .andExpect(jsonPath("$.message").value("요청한 정보를 찾을 수 없습니다."));
    }

    @Test
    void 검증_실패는_필드_이름_없이_한국어_문구만() throws Exception {
        mvc.perform(post("/valid").contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"\",\"inviteeId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("초대 메시지를 입력해야 합니다."));
    }

    @Test
    void 기본_문구만_있는_검증_실패는_공통_문구() throws Exception {
        mvc.perform(post("/valid").contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"hi\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
    }

    @Test
    void 지원하지_않는_Content_Type은_415() throws Exception {
        mvc.perform(post("/valid").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("REQUEST_009"));
    }

    @Test
    void 한국어_판별() {
        assertThat(CustomExceptionHandler.isUserMessage("must not be null")).isFalse();
        assertThat(CustomExceptionHandler.isUserMessage("식사 시간을 입력해야 합니다.")).isTrue();
    }
}
