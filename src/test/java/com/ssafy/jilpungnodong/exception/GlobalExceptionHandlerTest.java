package com.ssafy.jilpungnodong.exception;

import com.ssafy.jilpungnodong.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GlobalExceptionHandlerTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void returnsSuccessEnvelope() throws Exception {
        mvc.perform(get("/sample")).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value("ok"));
    }

    @Test
    void returnsBusinessStatusAndCode() throws Exception {
        mvc.perform(get("/sample/business")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    void returnsMemberNotFoundStatusAndCode() throws Exception {
        mvc.perform(get("/sample/member-missing")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("MEMBER_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("회원을 찾을 수 없습니다"));
    }

    @Test
    void returnsValidationFieldErrors() throws Exception {
        mvc.perform(post("/sample").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.email").value("이메일은 필수입니다"));
    }

    @Test
    void malformedJsonIsBadRequest() throws Exception {
        mvc.perform(post("/sample").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    void internalDetailsAreNotExposed() throws Exception {
        mvc.perform(get("/sample/failure")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("서버 오류가 발생했습니다"));
    }

    @Test
    void unsupportedMethodIsMethodNotAllowedWithAllowHeader() throws Exception {
        mvc.perform(put("/sample/read-only")).andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value("허용되지 않은 요청 방식입니다"));
    }

    @Test
    void unknownPathIsNotFound() throws Exception {
        mvc.perform(get("/sample/none")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("요청한 경로를 찾을 수 없습니다"));
    }

    @RestController
    static class SampleController {
        @GetMapping("/sample")
        ApiResponse<String> success() { return ApiResponse.ok("ok"); }
        @GetMapping("/sample/read-only")
        ApiResponse<String> readOnly() { return ApiResponse.ok("ok"); }
        @GetMapping("/sample/business")
        void business() { throw new BusinessException(ErrorCode.FORBIDDEN); }
        @GetMapping("/sample/member-missing")
        void missingMember() { throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND); }
        @GetMapping("/sample/failure")
        void failure() { throw new IllegalStateException("internal detail"); }
        @PostMapping("/sample")
        ApiResponse<String> create(@Valid @RequestBody SampleRequest request) {
            return ApiResponse.ok(request.email());
        }
    }

    record SampleRequest(@NotBlank(message = "이메일은 필수입니다") String email) {}
}
