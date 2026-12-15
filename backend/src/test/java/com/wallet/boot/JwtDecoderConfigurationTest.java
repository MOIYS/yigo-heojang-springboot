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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.wallet.auth.jwt.JwtTokenProvider;
import com.wallet.common.ErrorCode;
import com.wallet.member.domain.Member;

class JwtDecoderConfigurationTest {
    private static final String SECRET = "x".repeat(64);
    private static final Instant EXPIRATION = Instant.parse("2026-12-14T00:00:00Z");

    @ParameterizedTest
    @ValueSource(ints = {32, 48, 64})
    @DisplayName("32·48·64바이트 키에서 발급한 HS256 토큰을 검증한다")
    void decode_acceptsIssuedHs256Token(int keyBytes) {
        String secret = "x".repeat(keyBytes);
        Member member = Member.createSignupMember("test@example.com", "encoded-password", "회원", "별명");
        ReflectionTestUtils.setField(member, "memberId", 42L);
        String token = new JwtTokenProvider(secret).createAccessToken(member);

        var jwt = JwtDecoderConfiguration.createDecoder(secret, Clock.systemUTC()).decode(token);

        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    @DisplayName("64바이트 키로 서명한 HS256 토큰을 검증한다")
    void decode_acceptsHs256Token_whenKeyHas64Bytes() {
        String token = Jwts.builder()
            .setSubject("42")
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
            .compact();

        assertThat(JwtDecoderConfiguration.createDecoder(SECRET, Clock.systemUTC()).decode(token).getSubject())
            .isEqualTo("42");
    }

    @ParameterizedTest
    @EnumSource(value = SignatureAlgorithm.class, names = {"HS384", "HS512"})
    @DisplayName("64바이트 키로 서명한 HS384·HS512 토큰을 거부한다")
    void decode_rejectsToken_whenAlgorithmIsNotHs256(SignatureAlgorithm algorithm) {
        String token = Jwts.builder()
            .setSubject("42")
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), algorithm)
            .compact();
        var decoder = JwtDecoderConfiguration.createDecoder(SECRET, Clock.systemUTC());

        assertThatThrownBy(() -> decoder.decode(token)).isExactlyInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("만료 시각까지 허용하며 1밀리초가 지나면 만료로 판정한다")
    void decode_rejectsTokenOnlyAfterExpiration() {
        String token = Jwts.builder()
            .setSubject("42")
            .setExpiration(Date.from(EXPIRATION))
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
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
