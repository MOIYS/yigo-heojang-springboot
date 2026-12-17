package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ErrorCode;
import com.wallet.member.mapper.MemberMapper;

@SpringBootTest(classes = {WalletApplication.class, ApiSecurityIntegrationTest.FixedClockConfiguration.class},
    properties = "app.cors.allowed-origin=http://localhost:5173")
class ApiSecurityIntegrationTest {
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final String SECRET = "access-token-test-key-for-security-integration";
    private static final String SECRET_64_BYTES = SECRET + "-long-hmac-fixture";
    private static final String PROTECTED_PATH = "/api/members/me";
    private static final String HSTS_HEADER = "Strict-Transport-Security";
    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00.001Z");
    private static final long MEMBER_ID = 42L;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter securityFilterChain;

    @MockitoBean
    private MemberMapper memberMapper;

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/auth/login", "/api/auth/logout", "/api/auth/token", "/api/auth/signup",
        "/api/auth/signup/email-verifications", "/api/auth/signup/email-verifications/verify",
        "/api/auth/password/reset-link", "/api/auth/password/verify-code", "/api/auth/password/resets", "/api/terms"
    })
    @DisplayName("공개 경로는 잘못된 토큰이 있어도 인증을 건너뛴다")
    void authenticate_skipsPublicPaths(String path) throws Exception {
        var request = new MockHttpServletRequest("POST", path);
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer malformed");

        assertPasses(request);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("OPTIONS 요청은 인증을 건너뛴다")
    void authenticate_skipsOptions() throws Exception {
        assertPasses(new MockHttpServletRequest("OPTIONS", PROTECTED_PATH));
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("API 밖의 요청과 ERROR 디스패치는 인증을 건너뛴다")
    void authenticate_skipsOutsideApiRequests() throws Exception {
        assertPasses(new MockHttpServletRequest("GET", "/outside"));

        var errorDispatch = new MockHttpServletRequest("GET", PROTECTED_PATH);
        errorDispatch.setDispatcherType(DispatcherType.ERROR);
        assertPasses(errorDispatch);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("공개 경로 뒤에 슬래시가 붙으면 인증을 요구한다")
    void authenticate_rejectsMissingToken_whenPublicPathHasTrailingSlash() throws Exception {
        assertError(filterError(new MockHttpServletRequest("POST", "/api/auth/login/")),
            ErrorCode.ACCESS_TOKEN_INVALID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"Basic token", "bearer token", "Bearer ", "Bearer   ", "Bearer malformed"})
    @DisplayName("토큰이 없거나 잘못된 요청에는 ACCESS_TOKEN_INVALID를 반환한다")
    void authenticate_rejectsMissingOrInvalidToken(String authorization) throws Exception {
        var request = new MockHttpServletRequest("GET", PROTECTED_PATH);
        if (authorization != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, authorization);
        }

        assertError(filterError(request), ErrorCode.ACCESS_TOKEN_INVALID);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("서명이 변조된 토큰에는 ACCESS_TOKEN_INVALID를 반환한다")
    void authenticate_rejectsTamperedToken() throws Exception {
        String validToken = token(Long.toString(MEMBER_ID), NOW.plusSeconds(60));
        int signatureStart = validToken.lastIndexOf('.') + 1;
        char replacement = validToken.charAt(signatureStart) == 'A' ? 'B' : 'A';
        String tampered = validToken.substring(0, signatureStart) + replacement
            + validToken.substring(signatureStart + 1);

        assertError(filterError(bearer(tampered)), ErrorCode.ACCESS_TOKEN_INVALID);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("회원 번호가 잘못된 토큰에는 ACCESS_TOKEN_INVALID를 반환한다")
    void authenticate_rejectsInvalidMemberId() throws Exception {
        assertError(filterError(bearer(token("not-a-member-id", NOW.plusSeconds(60)))),
            ErrorCode.ACCESS_TOKEN_INVALID);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("만료 1밀리초 뒤에는 ACCESS_TOKEN_EXPIRED를 반환한다")
    void authenticate_rejectsTokenImmediatelyAfterExpiration() throws Exception {
        var request = bearer(token(Long.toString(MEMBER_ID), NOW.minusMillis(1)));
        request.addHeader(HttpHeaders.ORIGIN, ALLOWED_ORIGIN);

        var response = filterError(request);

        assertError(response, ErrorCode.ACCESS_TOKEN_EXPIRED);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(ALLOWED_ORIGIN);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isEqualTo("true");
        assertThat(response.getHeaders(HttpHeaders.VARY)).containsExactlyInAnyOrder(
            HttpHeaders.ORIGIN, HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS
        );
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("활성 회원의 번호를 인증 principal에 설정한다")
    void authenticate_setsMemberPrincipal_whenMemberIsActive() throws Exception {
        when(memberMapper.findStatusById(MEMBER_ID)).thenReturn("ACTIVE");
        var request = bearer(token(Long.toString(MEMBER_ID), NOW.plusSeconds(60)));

        assertPasses(securityFilterChain, request, ApiSecurityIntegrationTest::assertMemberPrincipal);
    }

    @ParameterizedTest
    @CsvSource(value = {"SUSPENDED,MEMBER_SUSPENDED", "WITHDRAWN,MEMBER_WITHDRAWN", ",MEMBER_NOT_FOUND"})
    @DisplayName("인증을 완료할 수 없는 회원에게 상태별 오류를 반환한다")
    void authenticate_returnsErrorForMemberStatus(String status, ErrorCode errorCode) throws Exception {
        when(memberMapper.findStatusById(MEMBER_ID)).thenReturn(status);

        assertError(filterError(bearer(token(Long.toString(MEMBER_ID), NOW.plusSeconds(60)))), errorCode);
    }

    @Test
    @DisplayName("정지 회원의 403 응답에 기본 보안 헤더가 포함된다")
    void authenticate_writesSecurityHeaders_whenMemberIsSuspended() throws Exception {
        when(memberMapper.findStatusById(MEMBER_ID)).thenReturn("SUSPENDED");

        var response = filterError(bearer(token(Long.toString(MEMBER_ID), NOW.plusSeconds(60))));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL))
            .isEqualTo("no-cache, no-store, max-age=0, must-revalidate");
        assertThat(response.getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(response.getHeader(HttpHeaders.EXPIRES)).isEqualTo("0");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("X-XSS-Protection")).isEqualTo("0");
        assertThat(response.getHeader(HSTS_HEADER)).isNull();
    }

    @Test
    @DisplayName("HTTP 요청의 응답에는 HSTS 헤더가 없다")
    void filter_omitsHsts_whenRequestIsInsecure() throws Exception {
        var response = assertPasses(new MockHttpServletRequest("GET", "/api/terms"));

        assertThat(response.getHeader(HSTS_HEADER)).isNull();
    }

    @Test
    @DisplayName("보안 연결 요청의 응답에 기본 HSTS 헤더가 포함된다")
    void filter_writesHsts_whenRequestIsSecure() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/terms");
        request.setScheme("https");
        request.setSecure(true);

        var response = assertPasses(request);

        assertThat(response.getHeader(HSTS_HEADER)).isEqualTo("max-age=31536000 ; includeSubDomains");
    }

    @Nested
    @SpringBootTest(classes = {WalletApplication.class, FixedClockConfiguration.class}, properties = {
        "app.cors.allowed-origin=" + ALLOWED_ORIGIN, "test.jwt.decoder-secret=" + SECRET_64_BYTES
    })
    class HmacAlgorithmRejection {
        @Autowired
        @Qualifier("springSecurityFilterChain")
        private Filter securityFilterChain;

        @Test
        @DisplayName("64바이트 키의 HS256 토큰으로 인증한 활성 회원의 번호를 인증 principal에 설정한다")
        void authenticate_setsMemberPrincipal_whenActiveMemberUsesHs256Token(@Autowired MemberMapper memberMapper)
            throws Exception {
            when(memberMapper.findStatusById(MEMBER_ID)).thenReturn("ACTIVE");
            var request = bearer(token(Long.toString(MEMBER_ID), NOW.plusSeconds(60), SECRET_64_BYTES,
                SignatureAlgorithm.HS256));

            assertPasses(securityFilterChain, request, ApiSecurityIntegrationTest::assertMemberPrincipal);
        }

        @ParameterizedTest
        @EnumSource(value = SignatureAlgorithm.class, names = {"HS384", "HS512"})
        @DisplayName("64바이트 키의 HS384·HS512 토큰에 401 ACCESS_TOKEN_INVALID를 반환한다")
        void authenticate_rejectsToken_whenAlgorithmIsNotHs256(SignatureAlgorithm algorithm) throws Exception {
            String token = token(Long.toString(MEMBER_ID), NOW.plusSeconds(60), SECRET_64_BYTES, algorithm);

            assertError(filterError(securityFilterChain, bearer(token)), ErrorCode.ACCESS_TOKEN_INVALID);
        }
    }

    private MockHttpServletResponse assertPasses(MockHttpServletRequest request) throws Exception {
        return assertPasses(securityFilterChain, request);
    }

    private static MockHttpServletResponse assertPasses(Filter securityFilterChain, MockHttpServletRequest request)
        throws Exception {
        return assertPasses(securityFilterChain, request, () -> {});
    }

    private static MockHttpServletResponse assertPasses(
        Filter securityFilterChain, MockHttpServletRequest request, Runnable assertAuthentication
    ) throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        securityFilterChain.doFilter(request, response, (downstreamRequest, downstreamResponse) -> {
            assertAuthentication.run();
            chain.doFilter(downstreamRequest, downstreamResponse);
        });
        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        return response;
    }

    private static void assertMemberPrincipal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isEqualTo(new AuthenticatedMember(MEMBER_ID));
    }

    private MockHttpServletResponse filterError(MockHttpServletRequest request) throws Exception {
        return filterError(securityFilterChain, request);
    }

    private static MockHttpServletResponse filterError(Filter securityFilterChain, MockHttpServletRequest request)
        throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        securityFilterChain.doFilter(request, response, chain);
        assertThat(chain.getRequest()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        return response;
    }

    private static void assertError(MockHttpServletResponse response, ErrorCode errorCode) throws Exception {
        assertThat(response.getStatus()).isEqualTo(errorCode.getStatus().value());
        assertThat(response.getContentType()).isEqualTo("application/json;charset=UTF-8");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
            "{\"success\":false,\"code\":\"" + errorCode.getCode() + "\",\"message\":\""
                + errorCode.getMessage() + "\",\"data\":null}");
        assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isNull();
    }

    private static MockHttpServletRequest bearer(String token) {
        var request = new MockHttpServletRequest("GET", PROTECTED_PATH);
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return request;
    }

    private static String token(String subject, Instant expiresAt) {
        return token(subject, expiresAt, SECRET, SignatureAlgorithm.HS256);
    }

    private static String token(String subject, Instant expiresAt, String secret, SignatureAlgorithm algorithm) {
        return Jwts.builder()
            .setSubject(subject)
            .setExpiration(Date.from(expiresAt))
            .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), algorithm)
            .compact();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        JwtDecoder fixedJwtDecoder(@Value("${test.jwt.decoder-secret:" + SECRET + "}") String secret) {
            return JwtDecoderConfiguration.createDecoder(secret, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
