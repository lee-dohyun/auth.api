package com.dh.auth.controller;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.dh.auth.config.Messages;
import com.dh.auth.service.PhoneVerificationService;
import com.dh.auth.service.sms.SmsSendFailedException;

class PhoneControllerTest {

    @Test
    @DisplayName("벤더가 발송을 거절하면 500 이 아니라 503 과 한국어 안내를 돌려준다")
    void 벤더_발송_실패는_503_안내() throws Exception {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        PhoneVerificationService service = mock(PhoneVerificationService.class);
        doThrow(new SmsSendFailedException("InactiveApiKey")).when(service).sendOtp("+821012345678");

        MockMvcBuilders.standaloneSetup(new PhoneController(service, new Messages(source))).build()
                .perform(post("/api/auth/phone/send-otp")
                        .header("Accept-Language", "ko")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+821012345678\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("현재 휴대폰 인증을 이용할 수 없습니다. 잠시 후 다시 시도해 주세요."));
    }
}
