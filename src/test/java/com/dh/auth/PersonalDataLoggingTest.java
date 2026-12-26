package com.dh.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.Messages;
import com.dh.auth.controller.AuthController;
import com.dh.auth.dto.AuthDtos.LoginRequest;
import com.dh.auth.dto.AuthDtos.SignupRequest;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberWithdrawalService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.PhoneVerificationService;
import com.dh.auth.service.sms.MockSmsProvider;
import com.dh.auth.service.sms.SmsSendFailedException;
import com.dh.auth.service.sms.SolapiSmsProvider;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import net.nurigo.sdk.message.request.SingleMessageSendingRequest;
import net.nurigo.sdk.message.service.DefaultMessageService;

/**
 * 호출부가 이메일·이름·전화번호 대신 sub 나 마스킹 값을 남기는지 고정한다(gateway#432).
 *
 * <p>JSON 출력 단계의 마스킹은 켜지 않은 채 본다 — 이름은 그 단계에서 못 가리므로 호출부가 지켜야 한다.
 */
@ExtendWith(OutputCaptureExtension.class)
class PersonalDataLoggingTest {

    private static final String SUB = "sub-1";
    private static final String EMAIL = "hong@example.com";
    private static final String NAME = "홍길동";
    private static final String PHONE = "+821099998888";

    private final KeycloakClient keycloakClient = mock(KeycloakClient.class);
    private final MemberService memberService = mock(MemberService.class);
    private final PhoneVerificationService phoneVerificationService = mock(PhoneVerificationService.class);
    private final EmailOtpService emailOtpService = mock(EmailOtpService.class);
    private final AuthController controller = new AuthController(
            keycloakClient,
            mock(EmailVerificationService.class),
            emailOtpService,
            phoneVerificationService,
            memberService,
            mock(MemberWithdrawalService.class),
            mock(CustomerJwtVerifier.class),
            mock(Messages.class),
            ".posselect.com",
            "https://customer.posselect.com");

    @BeforeEach
    void setUp() {
        KeycloakClient.TokenResponse token = new KeycloakClient.TokenResponse("access", 300, "refresh", false);
        KeycloakClient.UserInfo user = new KeycloakClient.UserInfo(SUB, EMAIL, NAME, true);
        when(keycloakClient.passwordGrant(anyString(), anyString(), anyBoolean())).thenReturn(token);
        when(keycloakClient.authorizationCodeGrant(anyString(), anyString())).thenReturn(token);
        when(keycloakClient.findUser(EMAIL)).thenReturn(user);
        when(keycloakClient.userInfo("access")).thenReturn(user);
        when(emailOtpService.isVerified(EMAIL, SignupPurpose.CUSTOMER_SIGNUP, "token")).thenReturn(true);
        when(phoneVerificationService.isRecentlyVerified(PHONE)).thenReturn(true);
    }

    @Test
    @DisplayName("로그인 성공 로그")
    void login(CapturedOutput output) {
        controller.login(new LoginRequest(EMAIL, "pw", false));

        assertThat(output.getOut()).contains("로그인 성공 - 고객번호=" + SUB);
        assertNoPersonalData(output);
    }

    @Test
    @DisplayName("소셜 로그인 신규 가입·성공 로그")
    void socialLogin(CapturedOutput output) {
        controller.callback("code", "state", null, "state", new MockHttpServletRequest());

        assertThat(output.getOut()).contains("신규 가입 - 고객번호=" + SUB, "소셜 로그인 성공 - 고객번호=" + SUB);
        assertNoPersonalData(output);
    }

    @Test
    @DisplayName("좀비 유저 정리·가입 롤백 로그")
    void signupRollback(CapturedOutput output) {
        when(keycloakClient.createUser(EMAIL, NAME, "pw")).thenReturn(true, false);
        doThrow(new IllegalStateException("db down"))
                .when(memberService).createMemberForSignup(anyString(), anyString(), anyBoolean());

        assertThatThrownBy(() -> controller.signup(new SignupRequest(EMAIL, "pw", NAME, PHONE, "token", false)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(output.getOut()).contains("재가입을 시도합니다. sub=" + SUB, "롤백(삭제)합니다. sub=" + SUB);
        assertNoPersonalData(output);
    }

    @Test
    @DisplayName("인증·비밀번호 재설정 메일 발송 실패 로그")
    void mailFailure(CapturedOutput output) {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));
        EmailVerificationService service = new EmailVerificationService(
                mailSender, mock(Messages.class), "https://customer.posselect.com", "from@posselect.com", "PosSelect");

        service.sendVerificationEmail(EMAIL, NAME, "token");
        service.sendPasswordResetEmail(EMAIL, NAME, "token");

        assertThat(output.getOut()).contains("인증 메일 발송 실패 (email=***@", "재설정 메일 발송 실패 (email=***@");
        assertNoPersonalData(output);
    }

    @Test
    @DisplayName("문자 발송 로그(목·Solapi)")
    void sms(CapturedOutput output) {
        new MockSmsProvider().sendSms(PHONE, "본문");

        DefaultMessageService messageService = mock(DefaultMessageService.class);
        when(messageService.sendOne(any(SingleMessageSendingRequest.class))).thenThrow(new RuntimeException("inactive"));
        SolapiSmsProvider solapi = new SolapiSmsProvider("", "", "01000000000", new SimpleMeterRegistry());
        ReflectionTestUtils.setField(solapi, "messageService", messageService);
        assertThatThrownBy(() -> solapi.sendSms(PHONE, "본문")).isInstanceOf(SmsSendFailedException.class);

        assertThat(output.getOut()).contains("[MOCK SMS] ***8888", "SMS 발송 실패. 수신자: ***8888");
        assertNoPersonalData(output);
    }

    private static void assertNoPersonalData(CapturedOutput output) {
        assertThat(output.getOut()).doesNotContain(EMAIL, NAME, "99998888");
    }
}
