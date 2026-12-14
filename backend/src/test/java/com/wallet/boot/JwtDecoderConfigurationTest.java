package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.wallet.auth.jwt.JwtTokenProvider;
import com.wallet.common.ErrorCode;
import com.wallet.member.domain.Member;

class JwtDecoderConfigurationTest {
    private static final String SECRET = "x".repeat(64);
    private static final Instant EXPIRATION = Instant.parse("2026-12-14T00:00:00Z");

    @ParameterizedTest
    @CsvSource({"32,HS256", "48,HS384", "64,HS512"})
    @DisplayName("기존 발급기가 키 길이에 따라 서명한 토큰을 검증한다")
    void decode_acceptsTokensFromExistingIssuer(int keyBytes, String algorithm) {
        String secret = "x".repeat(keyBytes);
        Member member = Member.createSignupMember("test@example.com", "encoded-password", "회원", "별명");
        ReflectionTestUtils.setField(member, "memberId", 42L);
        String token = new JwtTokenProvider(secret).createAccessToken(member);

        var jwt = JwtDecoderConfiguration.createDecoder(secret, Clock.systemUTC()).decode(token);

        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getHeaders()).containsEntry("alg", algorithm);
    }

    @Test
    @DisplayName("키 길이가 충분하면 기존 발급기의 기본값보다 짧은 HMAC 알고리즘도 검증한다")
    void decode_acceptsCompatibleHmacAlgorithm() {
        String token = Jwts.builder()
            .setSubject("42")
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
            .compact();

        assertThat(JwtDecoderConfiguration.createDecoder(SECRET, Clock.systemUTC()).decode(token).getSubject())
            .isEqualTo("42");
    }

    @Test
    @DisplayName("만료 시각까지 허용하며 1밀리초가 지나면 만료로 판정한다")
    void decode_rejectsTokenOnlyAfterExpiration() {
        String token = Jwts.builder()
            .setSubject("42")
            .setExpiration(Date.from(EXPIRATION))
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
        var before = JwtDecoderConfiguration.createDecoder(SECRET, Clock.fixed(EXPIRATION.minusMillis(1), ZoneOffset.UTC));
        var at = JwtDecoderConfiguration.createDecoder(SECRET, Clock.fixed(EXPIRATION, ZoneOffset.UTC));
        var after = JwtDecoderConfiguration.createDecoder(SECRET, Clock.fixed(EXPIRATION.plusMillis(1), ZoneOffset.UTC));

        assertThat(before.decode(token).getSubject()).isEqualTo("42");
        assertThat(at.decode(token).getSubject()).isEqualTo("42");
        assertThatThrownBy(() -> after.decode(token)).isInstanceOfSatisfying(JwtValidationException.class,
            exception -> assertThat(exception.getErrors()).singleElement().satisfies(error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCESS_TOKEN_EXPIRED.getCode())));
    }
}
