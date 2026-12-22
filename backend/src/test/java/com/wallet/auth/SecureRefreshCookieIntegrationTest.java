package com.wallet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.wallet.boot.WalletApplication;

@SpringBootTest(classes = WalletApplication.class, properties = "auth.refresh-token.cookie-secure=true")
@Transactional
class SecureRefreshCookieIntegrationTest {
    private static final String EMAIL = "secure-cookie@example.com";
    private static final String PASSWORD = "password123!";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Secure를 켜면 로그인·재발급·로그아웃 응답에 Secure 쿠키가 포함된다")
    void refreshCookie_isSecure_whenEnabled() throws Exception {
        new JdbcTemplate(dataSource).update(
            "INSERT INTO member (email, password_hash, name, nickname, member_status) "
                + "VALUES (?, ?, '쿠키 통합 테스트 사용자', 'secure-cookie', 'ACTIVE')",
            EMAIL,
            new BCryptPasswordEncoder().encode(PASSWORD)
        );
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();

        var loginCookie = assertSecureCookie(mvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email":"%s","password":"%s"}
                    """.formatted(EMAIL, PASSWORD)))
            .andExpect(status().isOk())
            .andReturn());
        assertThat(loginCookie.getValue()).isNotBlank();
        assertThat(loginCookie.getMaxAge()).isEqualTo(43_200);

        var reissueCookie = assertSecureCookie(mvc.perform(post("/api/auth/token")
                .cookie(new Cookie(loginCookie.getName(), loginCookie.getValue())))
            .andExpect(status().isOk())
            .andReturn());
        assertThat(reissueCookie.getValue()).isNotBlank().isNotEqualTo(loginCookie.getValue());
        assertThat(reissueCookie.getMaxAge()).isBetween(1, 43_200);

        var logoutCookie = assertSecureCookie(mvc.perform(post("/api/auth/logout")
                .cookie(new Cookie(reissueCookie.getName(), reissueCookie.getValue())))
            .andExpect(status().isOk())
            .andReturn());
        assertThat(logoutCookie.getValue()).isEmpty();
        assertThat(logoutCookie.getMaxAge()).isZero();
    }

    private MockCookie assertSecureCookie(MvcResult result) {
        String header = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).isNotBlank();
        MockCookie cookie = MockCookie.parse(header);
        assertThat(cookie.getName()).isEqualTo("refreshToken");
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
        return cookie;
    }
}
