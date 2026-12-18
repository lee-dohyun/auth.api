package com.dh.auth.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.security.PasswordPolicyViolationException;
import com.dh.auth.security.PasswordPolicyViolationException.Rule;

/** 비밀번호 정책 위반 → 400 + 규칙 코드 + 요청 로케일 문구 계약 고정(gateway#327). */
class PasswordPolicyExceptionHandlerTest {

    @RestController
    static class ThrowingController {
        @PostMapping("/throw")
        void raise(@RequestParam Rule rule, @RequestParam(required = false) Integer minLength) {
            throw new PasswordPolicyViolationException(rule, minLength);
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new PasswordPolicyExceptionHandler(new Messages(source)))
                .build();
    }

    @Test
    @DisplayName("최소 길이 위반: 400, rule=MIN_LENGTH, 길이를 넣은 문구")
    void 최소길이() throws Exception {
        mvc.perform(post("/throw").param("rule", "MIN_LENGTH").param("minLength", "10")
                        .header("Accept-Language", "ko"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_POLICY_VIOLATION"))
                .andExpect(jsonPath("$.rule").value("MIN_LENGTH"))
                .andExpect(jsonPath("$.minLength").value(10))
                .andExpect(jsonPath("$.error").value("비밀번호는 10자 이상이어야 합니다."));
    }

    @Test
    @DisplayName("아이디와 같은 비밀번호: rule=NOT_USERNAME, 영어 요청이면 영어 문구")
    void 아이디와_같음_영어() throws Exception {
        mvc.perform(post("/throw").param("rule", "NOT_USERNAME").header("Accept-Language", "en"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.rule").value("NOT_USERNAME"))
                .andExpect(jsonPath("$.error").value("Password must not be the same as your ID (email)."));
    }

    @Test
    @DisplayName("규칙을 모를 때(Keycloak 22 가입 응답 등): rule=OTHER, 일반 문구")
    void 규칙_미상() throws Exception {
        mvc.perform(post("/throw").param("rule", "OTHER").header("Accept-Language", "ja"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.rule").value("OTHER"))
                .andExpect(jsonPath("$.error")
                        .value("パスワードがセキュリティ基準を満たしていません。別のパスワードを入力してください。"));
    }
}
