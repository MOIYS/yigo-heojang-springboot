package com.wallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import javax.sql.DataSource;

import com.wallet.auth.dto.PasswordResetCodeRequest;
import com.wallet.auth.dto.PasswordResetCodeVerifyRequest;
import com.wallet.auth.dto.SignupEmailVerificationConfirmRequest;
import com.wallet.auth.dto.SignupEmailVerificationRequest;
import com.wallet.auth.mapper.PasswordResetVerificationMapper;
import com.wallet.auth.mapper.SignupEmailVerificationMapper;
import com.wallet.auth.support.VerificationCodeGenerator;
import com.wallet.boot.WalletApplication;
import com.wallet.member.dto.SimplePasswordEmailVerificationVerifyRequest;
import com.wallet.member.mapper.SimplePasswordVerificationMapper;
import com.wallet.member.service.SimplePasswordVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(classes = WalletApplication.class)
@Transactional
class VerificationClockIntegrationTest {

    private static final String MEMBER_EMAIL = "clock-member@test.local";
    private static final String SIGNUP_EMAIL = "clock-signup@test.local";
    private static final String CODE = "123456";

    @Autowired private PasswordResetService passwordResetService;
    @Autowired private SignupEmailVerificationService signupEmailVerificationService;
    @Autowired private SimplePasswordVerificationService simplePasswordVerificationService;
    @Autowired private PasswordResetVerificationMapper passwordResetMapper;
    @Autowired private SignupEmailVerificationMapper signupMapper;
    @Autowired private SimplePasswordVerificationMapper simplePasswordMapper;

    @MockitoBean private VerificationCodeGenerator codeGenerator;
    @MockitoBean private EmailSender emailSender;

    @TestBean(name = "systemClock", methodName = "shiftedVerificationClock", enforceOverride = true)
    private Clock clock;

    private long memberId;

    @BeforeEach
    void issueCodes(@Autowired DataSource dataSource) {
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO member (email, password_hash, name, nickname) VALUES (?, ?, ?, ?)",
            MEMBER_EMAIL, "unused", "시계 검증 회원", "시계 검증");
        memberId = jdbc.queryForObject("SELECT member_id FROM member WHERE email = ?", Long.class, MEMBER_EMAIL);
        when(codeGenerator.generateSixDigitCode()).thenReturn(CODE);

        passwordResetService.sendResetCode(new PasswordResetCodeRequest(MEMBER_EMAIL));
        signupEmailVerificationService.sendVerificationCode(new SignupEmailVerificationRequest(SIGNUP_EMAIL));
        simplePasswordVerificationService.sendVerificationCode(memberId);
    }

    @Test
    @DisplayName("시스템 시계가 7일 뒤로 설정된 상태에서도, 새로 발급한 인증 코드는 정상 검증된다.")
    void verifyCode_acceptsNewCodes_whenClockIsAhead() {
        verifyIssuedCodes();

        assertThat(passwordResetMapper.findLatestByMemberIdForUpdate(memberId).getResetTokenHash()).isNotBlank();
        assertThat(signupMapper.findByEmailForUpdate(SIGNUP_EMAIL).getSignupTokenHash()).isNotBlank();
        assertThat(simplePasswordMapper.findLatestByMemberIdForUpdate(memberId).getChangeTokenHash()).isNotBlank();
    }

    @ParameterizedTest(name = "만료 기준 {0}ms")
    @CsvSource({"-1, 1", "0, 0", "1, 0"})
    @DisplayName("인증 코드 만료 시각 전까지만 검증 상태로 갱신할 수 있다")
    void verify_updatesOnlyBeforeCodeExpiry(long offsetMillis, int updatedRows) {
        var reset = passwordResetMapper.findLatestByMemberIdForUpdate(memberId);
        var signup = signupMapper.findByEmailForUpdate(SIGNUP_EMAIL);
        var simple = simplePasswordMapper.findLatestByMemberIdForUpdate(memberId);

        LocalDateTime resetExpiry = reset.getVerificationCodeExpiresAt();
        LocalDateTime signupExpiry = signup.getVerificationCodeExpiresAt();
        LocalDateTime simpleExpiry = simple.getVerificationCodeExpiresAt();
        assertThat(passwordResetMapper.verify(reset.getPasswordResetVerificationId(), "reset-token-hash",
            resetExpiry.plusMinutes(5), resetExpiry.plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
        assertThat(signupMapper.verify(signup.getSignupEmailVerificationId(), "signup-token-hash",
            signupExpiry.plusMinutes(5), signupExpiry.plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
        assertThat(simplePasswordMapper.verify(simple.getSimplePasswordVerificationId(), "change-token-hash",
            simpleExpiry.plusMinutes(5), simpleExpiry.plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
    }

    @ParameterizedTest(name = "만료 기준 {0}ms")
    @CsvSource({"-1, 1", "0, 0", "1, 0"})
    @DisplayName("인증 토큰 만료 시각 전까지만 사용 완료 상태로 갱신할 수 있다")
    void markAsUsed_updatesOnlyBeforeTokenExpiry(long offsetMillis, int updatedRows) {
        verifyIssuedCodes();

        var reset = passwordResetMapper.findLatestByMemberIdForUpdate(memberId);
        var signup = signupMapper.findByEmailForUpdate(SIGNUP_EMAIL);
        var simple = simplePasswordMapper.findLatestByMemberIdForUpdate(memberId);

        assertThat(passwordResetMapper.markAsUsed(reset.getPasswordResetVerificationId(),
            reset.getResetTokenExpiresAt().plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
        assertThat(signupMapper.markAsUsed(signup.getSignupEmailVerificationId(),
            signup.getSignupTokenExpiresAt().plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
        assertThat(simplePasswordMapper.markAsUsed(simple.getSimplePasswordVerificationId(),
            simple.getChangeTokenExpiresAt().plus(offsetMillis, ChronoUnit.MILLIS))).isEqualTo(updatedRows);
    }

    private void verifyIssuedCodes() {
        passwordResetService.verifyResetCode(new PasswordResetCodeVerifyRequest(MEMBER_EMAIL, CODE));
        signupEmailVerificationService.verifyCode(new SignupEmailVerificationConfirmRequest(SIGNUP_EMAIL, CODE));
        simplePasswordVerificationService.verifyCode(memberId, new SimplePasswordEmailVerificationVerifyRequest(CODE));
    }

    private static Clock shiftedVerificationClock() {
        ZoneId seoul = ZoneId.of("Asia/Seoul");
        return Clock.fixed(Clock.tickMillis(seoul).instant().plus(7, ChronoUnit.DAYS)
            .truncatedTo(ChronoUnit.SECONDS), seoul);
    }
}
