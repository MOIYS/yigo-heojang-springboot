package com.wallet.boot;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import javax.crypto.SecretKey;

import com.nimbusds.jose.JWSAlgorithm;
import io.jsonwebtoken.security.Keys;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.wallet.common.ErrorCode;

@Configuration(proxyBeanMethods = false)
class JwtDecoderConfiguration {
    @Bean
    JwtDecoder jwtDecoder(@Value("${JWT_ACCESS_TOKEN_SECRET}") String secret) {
        // 기존 JJWT 검증과 동일하게 JVM의 실제 시간을 밀리초 단위로 읽는다.
        return createDecoder(secret, Clock.tickMillis(ZoneOffset.UTC));
    }

    static JwtDecoder createDecoder(String secret, Clock clock) {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        SecretKey signingKey = Keys.hmacShaKeyFor(keyBytes);
        Set<JWSAlgorithm> algorithms = allowedAlgorithms(keyBytes.length);

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(signingKey)
            .jwtProcessorCustomizer(processor -> processor.setJWSKeySelector((header, context) ->
                algorithms.contains(header.getAlgorithm()) ? List.of(signingKey) : List.of()
            ))
            .build();
        decoder.setJwtValidator(jwt -> validateClaims(jwt, clock.instant()));
        return decoder;
    }

    private static Set<JWSAlgorithm> allowedAlgorithms(int keyBytes) {
        // 기존 검증은 키 길이를 충족하는 모든 HMAC 알고리즘을 허용했다.
        if (keyBytes >= 64) {
            return Set.of(JWSAlgorithm.HS256, JWSAlgorithm.HS384, JWSAlgorithm.HS512);
        }
        if (keyBytes >= 48) {
            return Set.of(JWSAlgorithm.HS256, JWSAlgorithm.HS384);
        }
        return Set.of(JWSAlgorithm.HS256);
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt, Instant now) {
        Instant expiresAt = jwt.getExpiresAt();
        if (expiresAt != null && now.isAfter(expiresAt)) {
            return failure(ErrorCode.ACCESS_TOKEN_EXPIRED);
        }

        Instant notBefore = jwt.getNotBefore();
        if (notBefore != null && now.isBefore(notBefore)) {
            return failure(ErrorCode.ACCESS_TOKEN_INVALID);
        }

        try {
            Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException exception) {
            return failure(ErrorCode.ACCESS_TOKEN_INVALID);
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult failure(ErrorCode errorCode) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(errorCode.getCode(), errorCode.getMessage(), null));
    }
}
