package com.wallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.servlet.http.Cookie;
import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.wallet.auth.support.RefreshTokenGenerator;
import com.wallet.boot.WalletApplication;
import com.wallet.common.util.Sha256Hasher;
import com.wallet.member.domain.WithdrawalReasonType;
import com.wallet.member.dto.MemberWithdrawRequest;
import com.wallet.member.service.MemberService;

@SpringBootTest(
    classes = WalletApplication.class,
    properties = "auth.refresh-token.rotation-grace-seconds=60"
)
class RefreshTokenRotationConcurrencyIntegrationTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime START_KST = LocalDateTime.parse("2026-12-11T23:59:59.456");
    private static final Instant START = START_KST.atZone(KST).toInstant();
    private static final String COOKIE = "refreshToken";
    private static final String PASSWORD = "password123!";
    private static final String NEW_PASSWORD = "changed123!";
    private static final long GRACE_SECONDS = 60;
    private static final int TIMEOUT_SECONDS = 15;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @Autowired
    private Sha256Hasher sha256Hasher;

    @Autowired
    private MemberService memberService;

    @TestBean(name = "systemClock", methodName = "rotationTestClock", enforceOverride = true)
    private Clock systemClock;

    @MockitoSpyBean
    private RefreshTokenGenerator refreshTokenGenerator;

    @MockitoSpyBean
    private RefreshTokenService refreshTokenService;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;
    private String email;
    private Long memberId;
    private String withdrawalTermCode;
    private ControlledClock clock;

    @BeforeEach
    void setUp() {
        clock = (ControlledClock) systemClock;
        clock.set(START);
        jdbc = new JdbcTemplate(dataSource);
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        String id = UUID.randomUUID().toString();
        email = "rotation-" + id + "@example.invalid";
        jdbc.update(
            "INSERT INTO member (email, password_hash, name, nickname, member_status) VALUES (?, ?, ?, ?, 'ACTIVE')",
            email, passwordEncoder.encode(PASSWORD), "회전 통합 테스트", "rotation-" + id.substring(0, 8)
        );
        memberId = jdbc.queryForObject("SELECT member_id FROM member WHERE email = ?", Long.class, email);
    }

    @AfterEach
    void cleanUp() {
        if (email != null) {
            jdbc.update("DELETE FROM password_reset_verification WHERE member_id = ?", memberId);
            jdbc.update("DELETE FROM refresh_token WHERE member_id = ?", memberId);
            if (withdrawalTermCode != null) {
                jdbc.update("DELETE FROM member_term_agreement WHERE member_id = ?", memberId);
                jdbc.update("DELETE FROM member_withdrawal WHERE member_id = ?", memberId);
                jdbc.update("DELETE FROM member_withdrawal_archive WHERE member_id = ?", memberId);
                jdbc.update(
                    "DELETE FROM term_version WHERE term_id = (SELECT term_id FROM term WHERE term_code = ?)",
                    withdrawalTermCode
                );
                jdbc.update("DELETE FROM term WHERE term_code = ?", withdrawalTermCode);
            }
            jdbc.update("DELETE FROM member WHERE member_id = ?", memberId);
        }
    }

    @Test
    @DisplayName("동일 토큰으로 재발급 요청 다섯 건이 경합하면 한 건만 회전한다")
    void reissueTokens_issuesOneNewToken_whenRequestsRace() throws Exception {
        String first = login();
        int requests = 5;
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> responses = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                responses.add(executor.submit(() -> {
                    ready.countDown();
                    await(start);
                    return reissue(first).andReturn();
                }));
            }
            try {
                await(ready);
            } finally {
                start.countDown();
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> response : responses) {
                MvcResult result = finish(response);
                statuses.add(result.getResponse().getStatus());
                if (result.getResponse().getStatus() == 409) {
                    assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
                    jsonPath("$.code").value("TOKEN_ALREADY_ROTATED").match(result);
                }
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409, 409, 409);
        }

        assertThat(activeTokenCount()).isEqualTo(1);
        assertThat(tokenCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("반복 재제출로 유예가 연장되지 않고 종료 시각에 family 폐기가 커밋된다")
    void reissueTokens_revokesFamily_whenGraceEnds() throws Exception {
        String first = login();
        clock.set(START.plusMillis(1_500));
        MvcResult switched = reissue(first).andExpect(status().isOk()).andReturn();
        String second = tokenFrom(switched);
        MockCookie cookie = MockCookie.parse(switched.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        assertThat(cookie.getMaxAge()).isEqualTo(43_198);
        assertThat(time(first, "created_at")).isEqualTo(START_KST);
        assertThat(time(first, "expires_at")).isEqualTo(START_KST.plusHours(12));
        assertThat(time(second, "expires_at")).isEqualTo(START_KST.plusHours(12));
        LocalDateTime rotationTime = LocalDateTime.parse("2026-12-12T00:00:00.956");
        assertThat(time(first, "revoked_at")).isEqualTo(rotationTime);

        Instant end = rotationTime.atZone(KST).toInstant().plusSeconds(GRACE_SECONDS);
        clock.set(end.minusMillis(200));
        assertConflict(first);
        clock.set(end.minusMillis(1));
        assertConflict(first);
        assertThat(time(first, "revoked_at")).isEqualTo(rotationTime);
        assertThat(tokenCount()).isEqualTo(2);

        clock.set(end);
        assertRefreshFailure(first);
        assertThat(reason(first)).isEqualTo("REISSUED");
        assertThat(reason(second)).isEqualTo("REUSE_DETECTED");
        assertThat(time(second, "revoked_at")).isEqualTo(rotationTime.plusSeconds(GRACE_SECONDS));
        assertRefreshFailure(second);
    }

    @Test
    @DisplayName("같은 밀리초에 연속 회전한 과거 토큰은 유예 안에도 해당 family만 폐기한다")
    void reissueTokens_revokesOnlyReusedFamily_whenTokenPredatesPredecessor() throws Exception {
        String originalToken = login();
        String otherDevice = login();
        String previousToken = rotate(originalToken);
        String newRefreshToken = rotate(previousToken);

        assertThat(time(originalToken, "revoked_at")).isEqualTo(time(previousToken, "revoked_at"));
        assertConflict(previousToken);
        assertRefreshFailure(originalToken);

        assertThat(reason(newRefreshToken)).isEqualTo("REUSE_DETECTED");
        assertRefreshFailure(newRefreshToken);
        assertThat(reason(otherDevice)).isNull();
        rotate(otherDevice);
        assertThat(activeTokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 회전된 토큰으로 로그아웃하면 활성 후속 토큰이 유지된다")
    void logout_preservesNewToken_whenTokenWasAlreadyRotated() throws Exception {
        String first = login();
        String second = rotate(first);

        logout(first).andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        assertThat(reason(second)).isNull();
        rotate(second);
    }

    @Test
    @DisplayName("활성 토큰을 확인한 로그아웃은 먼저 커밋된 회전의 후속 토큰을 폐기한다")
    void logout_revokesNewToken_whenRotationCommitsFirst() throws Exception {
        String first = login();

        try (ExecutorService executor = Executors.newFixedThreadPool(2);
             Gate rotating = new Gate();
             Gate loggingOut = new Gate()) {
            Future<String> refresh = executor.submit(() -> {
                clock.pauseOnRead(1, rotating);
                return rotate(first);
            });
            rotating.awaitArrival();
            Future<MvcResult> logout = executor.submit(() -> {
                clock.pauseOnRead(1, loggingOut);
                return logout(first).andExpect(status().isOk()).andReturn();
            });
            loggingOut.awaitArrival();

            rotating.release();
            String newRefreshToken = finish(refresh);
            loggingOut.release();
            finish(logout);

            assertThat(reason(newRefreshToken)).isEqualTo("LOGOUT");
            assertRefreshFailure(newRefreshToken);
            assertThat(activeTokenCount()).isZero();
        }
    }

    @Test
    @DisplayName("로그아웃이 먼저 커밋되면 경합한 재발급은 후속 토큰을 남기지 않는다")
    void reissueTokens_preservesLogout_whenLogoutCommitsFirst() throws Exception {
        String first = login();

        try (ExecutorService executor = Executors.newFixedThreadPool(2);
             Gate loggingOut = new Gate();
             Gate lookupGate = new Gate()) {
            Future<MvcResult> logout = executor.submit(() -> {
                clock.pauseOnRead(2, loggingOut);
                return logout(first).andExpect(status().isOk()).andReturn();
            });
            loggingOut.awaitArrival();
            observeRefreshLookup(first, lookupGate);
            Future<MvcResult> refresh = executor.submit(() -> assertRefreshFailure(first));
            lookupGate.awaitArrival();

            loggingOut.release();
            finish(logout);
            lookupGate.release();
            finish(refresh);
        }

        assertThat(reason(first)).isEqualTo("LOGOUT");
        assertThat(activeTokenCount()).isZero();
        assertThat(tokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("비밀번호 재설정이 먼저 커밋되면 경합한 재발급은 세션을 복구하지 않는다")
    void reissueTokens_preservesRevocation_whenPasswordResetCommitsFirst() throws Exception {
        String first = login();
        String resetToken = verifiedPasswordResetToken();

        try (ExecutorService executor = Executors.newFixedThreadPool(2);
             Gate resetting = new Gate();
             Gate lookupGate = new Gate()) {
            Future<MvcResult> reset = executor.submit(() -> {
                // 만료 검사와 사용 완료 처리 뒤의 리프레시 토큰 폐기에서 멈춘다.
                clock.pauseOnRead(3, resetting);
                return resetPassword(resetToken).andExpect(status().isOk()).andReturn();
            });
            resetting.awaitArrival();
            observeRefreshLookup(first, lookupGate);
            Future<MvcResult> refresh = executor.submit(() -> assertRefreshFailure(first));
            lookupGate.awaitArrival();

            resetting.release();
            finish(reset);
            lookupGate.release();
            finish(refresh);
        }

        assertThat(reason(first)).isEqualTo("PASSWORD_RESET");
        assertThat(activeTokenCount()).isZero();
        assertThat(tokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("재발급이 먼저 커밋되면 경합한 비밀번호 재설정이 후속 토큰을 폐기한다")
    void resetPassword_revokesNewToken_whenRotationCommitsFirst() throws Exception {
        String first = login();
        String resetToken = verifiedPasswordResetToken();
        CountDownLatch resetStarted = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2); Gate rotating = new Gate()) {
            Future<String> refresh = executor.submit(() -> {
                clock.pauseOnRead(1, rotating);
                return rotate(first);
            });
            rotating.awaitArrival();
            Future<MvcResult> reset = executor.submit(() -> {
                resetStarted.countDown();
                return resetPassword(resetToken).andExpect(status().isOk()).andReturn();
            });
            await(resetStarted);
            rotating.release();
            String newRefreshToken = finish(refresh);
            finish(reset);

            assertThat(reason(newRefreshToken)).isEqualTo("PASSWORD_RESET");
            assertRefreshFailure(newRefreshToken);
            assertThat(activeTokenCount()).isZero();
        }
    }

    @Test
    @DisplayName("후속 토큰 저장 실패 시 이전 토큰의 회전이 롤백된다")
    void reissueTokens_preservesOriginalToken_whenNewTokenInsertFails() throws Exception {
        String first = login();
        doReturn(first).when(refreshTokenGenerator).generate();

        reissue(first).andExpect(status().isInternalServerError())
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        assertThat(reason(first)).isNull();
        assertThat(time(first, "revoked_at")).isNull();
        assertThat(activeTokenCount()).isEqualTo(1);
        assertThat(tokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("비밀번호 재설정이 먼저 커밋되면 경합한 로그인은 자격 증명 불일치로 거부된다")
    void login_rejectsCredentials_whenPasswordResetCommitsFirst() throws Exception {
        String resetToken = verifiedPasswordResetToken();

        try (ExecutorService executor = Executors.newSingleThreadExecutor(); Gate verifying = new Gate()) {
            pauseAfterLoginPasswordCheck(verifying);
            Future<ResultActions> login = executor.submit(this::performLogin);
            verifying.awaitArrival();

            resetPassword(resetToken).andExpect(status().isOk());
            verifying.release();
            finish(login).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_CREDENTIAL_MISMATCH"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        }

        assertThat(activeTokenCount()).isZero();
    }

    @Test
    @DisplayName("로그인이 먼저 커밋되면 비밀번호 재설정이 로그인에서 발급한 리프레시 토큰을 폐기한다")
    void resetPassword_revokesLoginRefreshToken_whenLoginCommitsFirst() throws Exception {
        String resetToken = verifiedPasswordResetToken();
        CountDownLatch resetPasswordEncoded = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object hash = invocation.callRealMethod();
            resetPasswordEncoded.countDown();
            return hash;
        }).when(passwordEncoder).encode(NEW_PASSWORD);

        try (ExecutorService executor = Executors.newFixedThreadPool(2); Gate issuing = new Gate()) {
            Future<String> login = executor.submit(() -> {
                // createFamily가 토큰을 저장하기 직전 시각을 읽을 때 멈춘다.
                clock.pauseOnRead(1, issuing);
                return login();
            });
            issuing.awaitArrival();

            Future<MvcResult> reset = executor.submit(
                () -> resetPassword(resetToken).andExpect(status().isOk()).andReturn()
            );
            await(resetPasswordEncoded);
            assertThatThrownBy(() -> reset.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);

            issuing.release();
            String newRefreshToken = finish(login);
            finish(reset);

            assertThat(reason(newRefreshToken)).isEqualTo("PASSWORD_RESET");
            assertThat(activeTokenCount()).isZero();
        }
    }

    @Test
    @DisplayName("회원 탈퇴가 먼저 커밋되면 경합한 로그인은 탈퇴 회원 오류로 거부된다")
    void login_rejectsMember_whenWithdrawalCommitsFirst() throws Exception {
        Long termVersionId = createWithdrawalTermVersion();

        try (ExecutorService executor = Executors.newSingleThreadExecutor(); Gate verifying = new Gate()) {
            pauseAfterLoginPasswordCheck(verifying);
            Future<ResultActions> login = executor.submit(this::performLogin);
            verifying.awaitArrival();

            memberService.withdraw(
                memberId, new MemberWithdrawRequest(PASSWORD, WithdrawalReasonType.LOW_USAGE, null, termVersionId)
            );
            verifying.release();
            finish(login).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWN"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        }

        assertThat(activeTokenCount()).isZero();
    }

    private void pauseAfterLoginPasswordCheck(Gate gate) {
        doAnswer(invocation -> {
            boolean matches = (boolean) invocation.callRealMethod();
            if (matches) {
                gate.pause();
            }
            return matches;
        }).doCallRealMethod().when(passwordEncoder).matches(eq(PASSWORD), anyString());
    }

    private String login() throws Exception {
        return tokenFrom(performLogin().andExpect(status().isOk()).andReturn());
    }

    private ResultActions performLogin() throws Exception {
        return mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"%s","password":"%s"}
                """.formatted(email, PASSWORD)));
    }

    private String rotate(String token) throws Exception {
        return tokenFrom(reissue(token).andExpect(status().isOk()).andReturn());
    }

    private ResultActions reissue(String token) throws Exception {
        return mockMvc.perform(post("/api/auth/token").cookie(new Cookie(COOKIE, token)));
    }

    private ResultActions logout(String token) throws Exception {
        return mockMvc.perform(post("/api/auth/logout").cookie(new Cookie(COOKIE, token)));
    }

    private ResultActions resetPassword(String resetToken) throws Exception {
        return mockMvc.perform(post("/api/auth/password/resets")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"passwordResetToken":"%s","newPassword":"%s"}
                """.formatted(resetToken, NEW_PASSWORD)));
    }

    private String verifiedPasswordResetToken() {
        String token = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("""
            INSERT INTO password_reset_verification
               (member_id, verification_code_hash, verification_status, verification_code_expires_at,
                reset_token_hash, reset_token_expires_at, verified_at)
            VALUES (?, ?, 'VERIFIED', ?, ?, ?, ?)
            """, memberId, sha256Hasher.sha256("123456"), now.plusMinutes(5),
            sha256Hasher.sha256(token), now.plusMinutes(5), now);
        return token;
    }

    private Long createWithdrawalTermVersion() {
        withdrawalTermCode = "IT_LOGIN_WITHDRAWAL_" + memberId;
        jdbc.update("""
            INSERT INTO term (term_code, term_scope, term_name, is_required, term_status)
            VALUES (?, 'WITHDRAWAL', '탈퇴 안내', 1, 'ACTIVE')
            """, withdrawalTermCode);
        jdbc.update("""
            INSERT INTO term_version (term_id, version, content, effective_started_at)
            SELECT term_id, '1.0', '탈퇴 안내', NOW() FROM term WHERE term_code = ?
            """, withdrawalTermCode);
        return jdbc.queryForObject("""
            SELECT tv.term_version_id FROM term_version tv
            INNER JOIN term t ON t.term_id = tv.term_id WHERE t.term_code = ?
            """, Long.class, withdrawalTermCode);
    }

    private void assertConflict(String token) throws Exception {
        reissue(token).andExpect(status().isConflict())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.code").value("TOKEN_ALREADY_ROTATED"))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    private MvcResult assertRefreshFailure(String token) throws Exception {
        return reissue(token).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_FAILED"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andReturn();
    }

    private String tokenFrom(MvcResult result) {
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookie).isNotBlank();
        return MockCookie.parse(cookie).getValue();
    }

    private String reason(String token) {
        return jdbc.queryForObject(
            "SELECT revoke_reason FROM refresh_token WHERE token_hash = ?", String.class, sha256Hasher.sha256(token)
        );
    }

    private LocalDateTime time(String token, String column) {
        return jdbc.queryForObject(
            "SELECT " + column + " FROM refresh_token WHERE token_hash = ?",
            (row, index) -> row.getObject(1, LocalDateTime.class), sha256Hasher.sha256(token)
        );
    }

    private int activeTokenCount() {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM refresh_token WHERE member_id = ? AND revoked_at IS NULL", Integer.class, memberId
        );
    }

    private int tokenCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE member_id = ?", Integer.class, memberId);
    }

    private void observeRefreshLookup(String token, Gate gate) {
        RefreshTokenService spy = AopTestUtils.getUltimateTargetObject(refreshTokenService);
        doAnswer(invocation -> {
            Object storedRefreshToken = invocation.callRealMethod();
            gate.pause();
            return storedRefreshToken;
        }).when(spy).findToken(token);
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertThat(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    private static <T> T finish(Future<T> operation) throws Exception {
        return operation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static final class Gate implements AutoCloseable {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        void pause() throws InterruptedException {
            arrived.countDown();
            await(released);
        }

        void awaitArrival() throws InterruptedException {
            await(arrived);
        }

        void release() {
            released.countDown();
        }

        @Override
        public void close() {
            release();
        }
    }

    private static ControlledClock rotationTestClock() {
        return new ControlledClock();
    }

    static final class ControlledClock extends Clock {
        private volatile Instant instant = START;
        private final ThreadLocal<ReadPause> pause = new ThreadLocal<>();

        void set(Instant instant) {
            this.instant = instant;
        }

        void pauseOnRead(int read, Gate gate) {
            pause.set(new ReadPause(read, gate));
        }

        @Override
        public Instant instant() {
            ReadPause pending = pause.get();
            if (pending != null && pending.read() == 1) {
                pause.remove();
                try {
                    pending.gate().pause();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            } else if (pending != null) {
                pause.set(new ReadPause(pending.read() - 1, pending.gate()));
            }
            return instant;
        }

        @Override
        public ZoneId getZone() {
            return KST;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }

        private record ReadPause(int read, Gate gate) {}
    }
}
