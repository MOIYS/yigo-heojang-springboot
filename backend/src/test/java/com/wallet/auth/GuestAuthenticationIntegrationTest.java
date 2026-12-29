package com.wallet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;

import com.wallet.auth.service.EmailSender;
import com.wallet.boot.WalletApplication;
import com.wallet.chat.dto.ChatResponse;
import com.wallet.chat.service.ChatService;
import com.wallet.common.util.Sha256Hasher;

@SpringBootTest(classes = WalletApplication.class, properties = "demo.guest.enabled=true")
@Transactional
class GuestAuthenticationIntegrationTest {
    private static final String GUEST_EMAIL = "guest@demo.invalid";
    private static final String MEMBER_EMAIL = "ordinary-guest-test@fixture.invalid";
    private static final String MEMBER_PASSWORD = "ordinary123!";
    private static final String GUEST_LOGIN = "/api/auth/guest-login";

    @Autowired private WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter security;
    @Autowired private DataSource dataSource;
    @Autowired private PasswordEncoder encoder;
    @MockitoBean private EmailSender emailSender;
    @MockitoBean private ChatService chatService;

    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private long guestId;
    private long memberId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        jdbc = new JdbcTemplate(dataSource);
        guestId = insertMember(GUEST_EMAIL, "guest-fixture-hash", true);
        memberId = insertMember(MEMBER_EMAIL, encoder.encode(MEMBER_PASSWORD), false);
        jdbc.update("UPDATE guest_demo_refresh SET last_refreshed_on = CURRENT_DATE WHERE id = 1");
    }

    @Test
    @DisplayName("게스트 로그인은 일반 로그인과 같은 쿠키로 세션을 발급하고 재발급·로그아웃을 지원한다")
    void loginGuest_supportsRefreshAndLogout() throws Exception {
        MvcResult login = guestLogin();
        Cookie initialCookie = refreshCookie(login);
        assertThat(initialCookie.getValue()).isNotBlank();
        assertThat(initialCookie.isHttpOnly()).isTrue();
        assertThat(initialCookie.getPath()).isEqualTo("/");
        assertThat(initialCookie.getAttribute("SameSite")).isEqualTo("Lax");
        assertThat(initialCookie.getMaxAge()).isPositive();
        assertThat(initialCookie.getSecure()).isEqualTo(refreshCookie(memberLogin()).getSecure());

        MvcResult refresh = mvc.perform(post("/api/auth/token").cookie(initialCookie))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessToken").isNotEmpty()).andReturn();
        Cookie rotatedCookie = refreshCookie(refresh);
        assertThat(rotatedCookie.getValue()).isNotEqualTo(initialCookie.getValue());
        mvc.perform(get("/api/members/me").header(HttpHeaders.AUTHORIZATION, bearer(refresh)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.memberId").value(guestId));
        mvc.perform(request(HttpMethod.PATCH, "/api/members/me").header(HttpHeaders.AUTHORIZATION, bearer(refresh))
            .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"changed\"}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("GUEST_READ_ONLY"));

        MvcResult logout = mvc.perform(post("/api/auth/logout").cookie(rotatedCookie))
            .andExpect(status().isOk()).andReturn();
        assertThat(refreshCookie(logout).getMaxAge()).isZero();
        mvc.perform(post("/api/auth/token").cookie(rotatedCookie)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM refresh_token WHERE member_id = ? AND revoked_at IS NULL
            """, Long.class, guestId)).isZero();
    }

    @Test
    @DisplayName("게스트 세션 하나를 로그아웃해도 다른 세션은 재발급할 수 있다")
    void logout_preservesOtherGuestSession() throws Exception {
        Cookie first = refreshCookie(guestLogin());
        Cookie second = refreshCookie(guestLogin());

        mvc.perform(post("/api/auth/logout").cookie(first)).andExpect(status().isOk());

        mvc.perform(post("/api/auth/token").cookie(first)).andExpect(status().isUnauthorized());
        MvcResult refresh = mvc.perform(post("/api/auth/token").cookie(second)).andExpect(status().isOk()).andReturn();
        mvc.perform(get("/api/personalization").header(HttpHeaders.AUTHORIZATION, bearer(refresh)))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("게스트가 준비되기 전에는 로그인 세션을 발급하지 않는다")
    void loginGuest_returnsUnavailable_whenDemoNotReady() throws Exception {
        jdbc.update("UPDATE guest_demo_refresh SET last_refreshed_on = NULL WHERE id = 1");
        mvc.perform(post(GUEST_LOGIN)).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("GUEST_UNAVAILABLE"));
        jdbc.update("UPDATE guest_demo_refresh SET last_refreshed_on = CURRENT_DATE WHERE id = 1");
        jdbc.update("UPDATE member SET is_guest = FALSE WHERE member_id = ?", guestId);
        mvc.perform(post(GUEST_LOGIN)).andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE member_id = ?", Long.class, guestId))
            .isZero();
    }

    @Test
    @DisplayName("게스트는 조회, 추천과 채팅 요청을 보낼 수 있다")
    void guestAccess_allowsReadsAndRecommendation() throws Exception {
        String authorization = bearer(guestLogin());
        mvc.perform(get("/api/members/me").header(HttpHeaders.AUTHORIZATION, authorization)).andExpect(status().isOk());
        mvc.perform(head("/api/members/me").header(HttpHeaders.AUTHORIZATION, authorization)).andExpect(status().isOk());
        mvc.perform(options("/api/members/me")).andExpect(status().isOk());
        mvc.perform(json(post("/api/recommendations"), "{\"expectedAmount\":10000}")
            .header(HttpHeaders.AUTHORIZATION, authorization)).andExpect(status().isOk());
        ChatResponse reply = new ChatResponse();
        reply.setAnswer("추천 안내");
        when(chatService.ask(eq(guestId), any(), eq(authorization))).thenReturn(reply);
        mvc.perform(json(post("/api/chat"), "{\"question\":\"카드 추천\"}")
            .header(HttpHeaders.AUTHORIZATION, authorization)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.answer").value("추천 안내"));
    }

    @Test
    @DisplayName("게스트 변경 요청은 컨트롤러 진입 전에 차단되고 회원 데이터가 보존된다")
    void guestAccess_rejectsMutationsWithoutChangingData() throws Exception {
        String guestAuthorization = bearer(guestLogin());
        String memberAuthorization = bearer(memberLogin());
        var before = snapshot();
        for (Mutation mutation : mutations()) {
            mvc.perform(mutation.request(guestAuthorization)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("GUEST_READ_ONLY"));
        }
        assertThat(snapshot()).isEqualTo(before);

        for (Mutation mutation : mutations()) {
            MvcResult result = mvc.perform(mutation.request(memberAuthorization)).andReturn();
            assertThat(result.getHandler()).as("%s %s", mutation.method(), mutation.path()).isInstanceOf(HandlerMethod.class);
            assertThat(result.getResponse().getContentAsString()).doesNotContain("GUEST_READ_ONLY");
        }
        assertThat(jdbc.queryForObject("SELECT nickname FROM member WHERE member_id = ?", String.class, memberId))
            .isEqualTo("changed");
    }

    @Test
    @DisplayName("공개 재설정 경로의 게스트 요청은 메일을 보내거나 비밀번호를 바꾸지 않는다")
    void passwordReset_ignoresGuest() throws Exception {
        String hashBefore = jdbc.queryForObject("SELECT password_hash FROM member WHERE member_id = ?", String.class, guestId);
        String guestEmailBody = "{\"email\":\"" + GUEST_EMAIL + "\"}";
        MvcResult unknown = mvc.perform(json(post("/api/auth/password/reset-link"),
            "{\"email\":\"missing@fixture.invalid\"}")).andExpect(status().isAccepted()).andReturn();
        MvcResult guest = mvc.perform(json(post("/api/auth/password/reset-link"), guestEmailBody))
            .andExpect(status().isAccepted()).andReturn();
        assertThat(guest.getResponse().getContentAsString()).isEqualTo(unknown.getResponse().getContentAsString());
        assertThat(resetRows()).isEmpty();
        mvc.perform(json(post("/api/auth/password/verify-code"),
            "{\"email\":\"" + GUEST_EMAIL + "\",\"verificationCode\":\"123456\"}"))
            .andExpect(jsonPath("$.code").value("PASSWORD_RESET_CODE_INVALID"));
        assertThat(resetRows()).isEmpty();

        String existingToken = "fixture-reset-token";
        jdbc.update("""
            INSERT INTO password_reset_verification (member_id, verification_code_hash, verification_status,
                verification_code_expires_at, reset_token_hash, reset_token_expires_at, verified_at)
            VALUES (?, 'fixture-code-hash', 'VERIFIED', NOW() + INTERVAL 1 HOUR, ?, NOW() + INTERVAL 1 HOUR, NOW())
            """, guestId, new Sha256Hasher().sha256(existingToken));
        var fixture = resetRows();
        mvc.perform(json(post("/api/auth/password/resets"),
            "{\"passwordResetToken\":\"" + existingToken + "\",\"newPassword\":\"Unused123!\"}"))
            .andExpect(jsonPath("$.code").value("PASSWORD_RESET_TOKEN_INVALID"));
        assertThat(resetRows()).isEqualTo(fixture);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM member WHERE member_id = ?", String.class, guestId))
            .isEqualTo(hashBefore);
        verifyNoInteractions(emailSender);
    }

    private List<Mutation> mutations() {
        return List.of(new Mutation(HttpMethod.POST, "/api/user-cards", "{}"),
            new Mutation(HttpMethod.PATCH, "/api/user-cards/999999/representative", "{}"),
            new Mutation(HttpMethod.DELETE, "/api/user-cards/999999", "{}"),
            new Mutation(HttpMethod.POST, "/api/memberships", "{}"),
            new Mutation(HttpMethod.DELETE, "/api/memberships/999999", "{}"),
            new Mutation(HttpMethod.POST, "/api/payments", "{}"),
            new Mutation(HttpMethod.POST, "/api/payments/qr", "{}"),
            new Mutation(HttpMethod.POST, "/api/payments/qr/fixture/pay", "{}"),
            new Mutation(HttpMethod.POST, "/api/settlements/cancel", "{\"expenseId\":999999}"),
            new Mutation(HttpMethod.PATCH, "/api/members/me", "{\"nickname\":\"changed\"}"),
            new Mutation(HttpMethod.PUT, "/api/personalization", "{}"),
            new Mutation(HttpMethod.PATCH, "/api/notifications/999999/read", "{}"),
            new Mutation(HttpMethod.DELETE, "/api/notifications/999999", "{}"),
            new Mutation(HttpMethod.PATCH, "/api/notifications/settings", "{}"),
            new Mutation(HttpMethod.POST, "/api/members/me/simple-password/verifications", "{}"),
            new Mutation(HttpMethod.POST, "/api/members/me/simple-password/email-verifications", "{}"),
            new Mutation(HttpMethod.POST, "/api/members/me/simple-password/email-verifications/verify", "{}"),
            new Mutation(HttpMethod.PUT, "/api/members/me/simple-password", "{}"),
            new Mutation(HttpMethod.DELETE, "/api/members/me", "{}"),
            new Mutation(HttpMethod.POST, "/api/transactions/sync", "{}"));
    }

    private Map<String, List<Map<String, Object>>> snapshot() {
        var tables = List.of("member", "member_withdrawal", "user_card", "membership_register", "expense", "payment",
            "payment_qr", "point_wallet", "point_history", "member_preferred_category", "member_preferred_merchant",
            "member_personalization_category", "member_term_agreement", "notification", "notification_setting",
            "simple_password_verification", "password_reset_verification", "refresh_token");
        var rows = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (String table : tables) {
            rows.put(table, jdbc.queryForList("SELECT * FROM " + table + " WHERE member_id = ? ORDER BY 1", guestId));
        }
        return rows;
    }

    private List<Map<String, Object>> resetRows() {
        return jdbc.queryForList("SELECT * FROM password_reset_verification WHERE member_id = ? ORDER BY 1", guestId);
    }

    private long insertMember(String email, String hash, boolean guest) {
        jdbc.update("INSERT INTO member (email, password_hash, name, nickname, is_guest) VALUES (?, ?, ?, ?, ?)",
            email, hash, "fixture", "fixture", guest);
        return jdbc.queryForObject("SELECT member_id FROM member WHERE email = ?", Long.class, email);
    }

    private MvcResult guestLogin() throws Exception {
        return mvc.perform(post(GUEST_LOGIN)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.member.memberId").value(guestId))
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.data.refreshToken").doesNotExist()).andReturn();
    }

    private MvcResult memberLogin() throws Exception {
        return mvc.perform(json(post("/api/auth/login"),
            "{\"email\":\"" + MEMBER_EMAIL + "\",\"password\":\"" + MEMBER_PASSWORD + "\"}"))
            .andExpect(status().isOk()).andReturn();
    }

    private static String bearer(MvcResult result) throws Exception {
        return "Bearer " + JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
    }

    private static Cookie refreshCookie(MvcResult result) {
        return MockCookie.parse(result.getResponse().getHeader(HttpHeaders.SET_COOKIE));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private record Mutation(HttpMethod method, String path, String body) {
        MockHttpServletRequestBuilder request(String authorization) {
            return json(MockMvcRequestBuilders.request(method, path), body)
                .header(HttpHeaders.AUTHORIZATION, authorization);
        }
    }
}
