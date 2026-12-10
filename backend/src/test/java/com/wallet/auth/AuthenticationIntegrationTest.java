package com.wallet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import javax.sql.DataSource;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.wallet.auth.filter.JwtAuthenticationFilter;
import com.wallet.boot.WalletApplication;
import com.wallet.common.util.Sha256Hasher;

/**
 * 현재 인증 요구사항을 통합 테스트로 검증한다.
 *
 * <p>실제 Spring MVC, Service, MyBatis와 MySQL을 사용하며 테스트 데이터는
 * 각 테스트의 트랜잭션이 끝날 때 롤백한다.</p>
 *
 * <p>현재 요구사항인 Refresh Token 비회전과 재사용 허용은 후속 RTR 구현에서
 * 의도적으로 변경될 예정이다.</p>
 */
@SpringBootTest(classes = WalletApplication.class)
@Transactional
class AuthenticationIntegrationTest {
    private static final String EMAIL = "integration-auth@example.com";
    private static final String PASSWORD = "password123!";
    private static final String REFRESH_TOKEN_COOKIE = "refreshToken";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;
    private Long memberId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        jdbc = new JdbcTemplate(dataSource);

        String passwordHash = new BCryptPasswordEncoder().encode(PASSWORD);
        jdbc.update(
            "INSERT INTO member "
                + "(email, password_hash, name, nickname, member_status) "
                + "VALUES (?, ?, ?, ?, 'ACTIVE')",
            EMAIL,
            passwordHash,
            "인증 통합 테스트 사용자",
            "integration-auth"
        );
        memberId = jdbc.queryForObject(
            "SELECT member_id FROM member WHERE email = ?",
            Long.class,
            EMAIL
        );
    }

    @Test
    @DisplayName("로그인 - Access Token을 발급한다")
    void login_issuesAccessToken() throws Exception {
        MvcResult result = performLogin()
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
            .andReturn();
        assertThat(readAccessToken(result)).isNotBlank();
    }

    @Test
    @DisplayName("로그인 - HttpOnly 쿠키로 리프레시 세션을 발급한다")
    void login_establishesRefreshSession() throws Exception {
        MvcResult result = performLogin()
            .andExpect(jsonPath("$.data.refreshToken").doesNotExist())
            .andReturn();

        String setCookieHeader = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookieHeader)
            .contains("refreshToken=")
            .contains("HttpOnly")
            .contains("Path=/")
            .contains("Max-Age=43200")
            .contains("SameSite=Lax")
            .doesNotContain("Secure");

        String storedHash = jdbc.queryForObject(
            "SELECT token_hash FROM refresh_token WHERE member_id = ?",
            String.class,
            memberId
        );
        String refreshToken = extractRefreshToken(setCookieHeader);
        assertThat(storedHash)
            .isEqualTo(new Sha256Hasher().sha256(refreshToken))
            .isNotEqualTo(refreshToken);
        assertThat(activeRefreshTokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("토큰 재발급 - 새 Access Token을 발급한다")
    void reissue_issuesNewAccessToken() throws Exception {
        LoginSession session = login();
        waitUntilNextJwtSecond();

        MvcResult firstReissue = reissue(session.refreshToken());

        String firstAccessToken = readAccessToken(firstReissue);
        assertThat(firstAccessToken).isNotEqualTo(session.accessToken());
    }

    @Test
    @DisplayName("토큰 재발급 - 동일 Refresh Token의 재사용을 허용한다")
    void reissue_acceptsSameRefreshTokenAgain() throws Exception {
        LoginSession session = login();

        reissue(session.refreshToken());
        MvcResult secondReissue = reissue(session.refreshToken());

        assertThat(readAccessToken(secondReissue)).isNotBlank();
        assertThat(activeRefreshTokenCount()).isEqualTo(1);
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("재로그인 - 기존 기기의 세션을 유지한다")
    void relogin_preservesExistingSession() throws Exception {
        LoginSession firstSession = login();
        LoginSession secondSession = login();

        assertThat(secondSession.refreshToken()).isNotEqualTo(firstSession.refreshToken());
        String firstFamilyId = familyId(firstSession.refreshToken());
        assertThat(firstFamilyId).isNotBlank().isNotEqualTo(familyId(secondSession.refreshToken()));
        assertThat(activeRefreshTokenCount()).isEqualTo(2);
        reissue(firstSession.refreshToken());
        reissue(secondSession.refreshToken());
    }

    @Test
    @DisplayName("로그아웃 - 제시된 토큰의 family만 폐기한다")
    void logout_revokesOnlyPresentedFamily() throws Exception {
        LoginSession firstSession = login();
        LoginSession secondSession = login();
        String firstFamilyId = familyId(firstSession.refreshToken());

        String sameFamilyToken = "additional-token-in-first-family";
        jdbc.update(
            "INSERT INTO refresh_token (member_id, family_id, token_hash, expires_at) "
                + "VALUES (?, ?, ?, DATE_ADD(NOW(), INTERVAL 1 HOUR))",
            memberId,
            firstFamilyId,
            new Sha256Hasher().sha256(sameFamilyToken)
        );
        reissue(sameFamilyToken);

        logout(firstSession.refreshToken());

        assertThat(revokeReason(firstSession.refreshToken())).isEqualTo("LOGOUT");
        assertThat(revokeReason(sameFamilyToken)).isEqualTo("LOGOUT");
        assertThat(revokeReason(secondSession.refreshToken())).isNull();
        assertThat(activeRefreshTokenCount()).isEqualTo(1);
        assertRefreshFailure(firstSession.refreshToken());
        assertRefreshFailure(sameFamilyToken);
        reissue(secondSession.refreshToken());
    }

    @Test
    @DisplayName("비밀번호 재설정 - 회원의 모든 family를 폐기한다")
    void passwordReset_revokesRefreshTokensAcrossFamilies() throws Exception {
        LoginSession firstSession = login();
        LoginSession secondSession = login();
        String resetToken = "verified-password-reset-token";
        jdbc.update(
            "INSERT INTO password_reset_verification "
                + "(member_id, verification_code_hash, verification_status, verification_code_expires_at, "
                + "reset_token_hash, reset_token_expires_at, verified_at) "
                + "VALUES (?, ?, 'VERIFIED', DATE_ADD(NOW(), INTERVAL 5 MINUTE), "
                + "?, DATE_ADD(NOW(), INTERVAL 5 MINUTE), NOW())",
            memberId,
            new Sha256Hasher().sha256("123456"),
            new Sha256Hasher().sha256(resetToken)
        );

        mockMvc.perform(post("/api/auth/password/resets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"passwordResetToken":"%s","newPassword":"changed123!"}
                    """.formatted(resetToken)))
            .andExpect(status().isOk());

        assertFamilyTokensRevoked(firstSession, secondSession, "PASSWORD_RESET");
    }

    @Test
    @DisplayName("회원 탈퇴 - 회원의 모든 family를 폐기한다")
    void withdrawal_revokesRefreshTokensAcrossFamilies() throws Exception {
        LoginSession firstSession = login();
        LoginSession secondSession = login();
        jdbc.update(
            "INSERT INTO term (term_code, term_scope, term_name, is_required, term_status) "
                + "VALUES ('IT_AUTH_WITHDRAWAL', 'WITHDRAWAL', '탈퇴 안내', 1, 'ACTIVE')"
        );
        jdbc.update(
            "INSERT INTO term_version (term_id, version, content, effective_started_at) "
                + "SELECT term_id, '1.0', '탈퇴 안내', NOW() FROM term WHERE term_code = 'IT_AUTH_WITHDRAWAL'"
        );
        Long termVersionId = jdbc.queryForObject(
            "SELECT tv.term_version_id FROM term_version tv "
                + "INNER JOIN term t ON t.term_id = tv.term_id WHERE t.term_code = 'IT_AUTH_WITHDRAWAL'",
            Long.class
        );
        MockMvc authenticatedMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .addFilter(jwtAuthenticationFilter, "/api/*")
            .build();

        authenticatedMvc.perform(delete("/api/members/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstSession.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"password":"%s","reasonType":"LOW_USAGE","termVersionId":%d}
                    """.formatted(PASSWORD, termVersionId)))
            .andExpect(status().isOk());

        assertFamilyTokensRevoked(firstSession, secondSession, "MEMBER_WITHDRAWN");
    }

    @Test
    @DisplayName("로그아웃 - Refresh Token을 폐기한다")
    void logout_revokesRefreshToken() throws Exception {
        LoginSession session = login();

        logout(session.refreshToken());

        assertThat(revokeReason(session.refreshToken())).isEqualTo("LOGOUT");
        assertThat(activeRefreshTokenCount()).isZero();
        assertRefreshFailure(session.refreshToken());
    }

    @Test
    @DisplayName("로그아웃 - Refresh Token 쿠키를 만료시킨다")
    void logout_expiresRefreshCookie() throws Exception {
        LoginSession session = login();

        MvcResult result = logout(session.refreshToken());

        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
            .contains("refreshToken=")
            .contains("Max-Age=0")
            .contains("HttpOnly")
            .contains("Path=/")
            .contains("SameSite=Lax");
    }

    @Test
    @DisplayName("토큰 재발급 실패 - 일부 변경된 opaque Refresh Token을 상태 코드와 오류 본문으로 거부한다")
    void reissue_rejectsModifiedRefreshToken() throws Exception {
        // given
        LoginSession session = login();
        String modifiedToken = modifyToken(session.refreshToken());

        // when & then
        assertRefreshFailure(modifiedToken);
    }

    @Test
    @DisplayName("토큰 재발급 실패 - DB 유효기간이 지난 Refresh Token을 거부한다")
    void reissue_rejectsExpiredRefreshToken() throws Exception {
        // given
        LoginSession session = login();
        jdbc.update(
            "UPDATE refresh_token SET expires_at = DATE_SUB(NOW(), INTERVAL 1 SECOND) "
                + "WHERE token_hash = ?",
            new Sha256Hasher().sha256(session.refreshToken())
        );

        // when & then
        assertRefreshFailure(session.refreshToken());
    }

    private LoginSession login() throws Exception {
        MvcResult result = performLogin().andReturn();
        String setCookieHeader = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookieHeader).isNotBlank();
        return new LoginSession(readAccessToken(result), extractRefreshToken(setCookieHeader));
    }

    private ResultActions performLogin() throws Exception {
        String requestBody = "{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}";

        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.code").value("SUCCESS"));
    }

    private MvcResult reissue(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/token")
                .cookie(refreshTokenCookie(refreshToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andReturn();
    }

    private void assertRefreshFailure(String refreshToken) throws Exception {
        mockMvc.perform(post("/api/auth/token")
                .cookie(refreshTokenCookie(refreshToken)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_FAILED"))
            .andExpect(jsonPath("$.message").value("토큰 갱신에 실패했습니다."))
            .andExpect(jsonPath("$.data").doesNotExist());
    }

    private MvcResult logout(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/logout")
                .cookie(refreshTokenCookie(refreshToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andReturn();
    }

    private Cookie refreshTokenCookie(String refreshToken) {
        return new Cookie(REFRESH_TOKEN_COOKIE, refreshToken);
    }

    private String readAccessToken(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
    }

    private String extractRefreshToken(String setCookieHeader) {
        String cookiePair = setCookieHeader.substring(0, setCookieHeader.indexOf(';'));
        return cookiePair.substring((REFRESH_TOKEN_COOKIE + "=").length());
    }

    private String modifyToken(String token) {
        int index = token.length() / 2;
        char original = token.charAt(index);
        char replacement = original == 'a' ? 'b' : 'a';
        return token.substring(0, index)
            + replacement
            + token.substring(index + 1);
    }

    private int refreshTokenCount() {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM refresh_token WHERE member_id = ?",
            Integer.class,
            memberId
        );
    }

    private int activeRefreshTokenCount() {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM refresh_token "
                + "WHERE member_id = ? AND revoked_at IS NULL AND expires_at > NOW()",
            Integer.class,
            memberId
        );
    }

    private String revokeReason(String refreshToken) {
        return jdbc.queryForObject(
            "SELECT revoke_reason FROM refresh_token WHERE token_hash = ?",
            String.class,
            new Sha256Hasher().sha256(refreshToken)
        );
    }

    private String familyId(String refreshToken) {
        return jdbc.queryForObject(
            "SELECT family_id FROM refresh_token WHERE token_hash = ?",
            String.class,
            new Sha256Hasher().sha256(refreshToken)
        );
    }

    private void assertFamilyTokensRevoked(LoginSession firstSession, LoginSession secondSession, String reason)
        throws Exception {
        assertThat(familyId(firstSession.refreshToken())).isNotEqualTo(familyId(secondSession.refreshToken()));
        assertThat(revokeReason(firstSession.refreshToken())).isEqualTo(reason);
        assertThat(revokeReason(secondSession.refreshToken())).isEqualTo(reason);
        assertThat(activeRefreshTokenCount()).isZero();
        assertRefreshFailure(firstSession.refreshToken());
        assertRefreshFailure(secondSession.refreshToken());
    }

    private void waitUntilNextJwtSecond() throws InterruptedException {
        long issuedAtSecond = System.currentTimeMillis() / 1000;
        while (System.currentTimeMillis() / 1000 == issuedAtSecond) {
            Thread.sleep(10);
        }
    }

    private record LoginSession(
        String accessToken,
        String refreshToken
    ) {}
}
