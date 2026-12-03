package com.wallet.auth.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefreshTokenGeneratorTest {
    private final RefreshTokenGenerator refreshTokenGenerator = new RefreshTokenGenerator();

    @Test
    @DisplayName("Refresh Token 생성 - 32바이트 난수를 패딩 없는 URL-safe Base64로 인코딩한다")
    void generate_returnsUrlSafeBase64Encoded32Bytes() {
        String token = refreshTokenGenerator.generate();

        assertThat(token).hasSize(43);
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
    }

    @Test
    @DisplayName("Refresh Token 생성 - 반복 호출마다 서로 다른 토큰을 생성한다")
    void generate_returnsDistinctTokens() {
        Set<String> tokens = new HashSet<>();

        for (int i = 0; i < 100; i++) {
            tokens.add(refreshTokenGenerator.generate());
        }

        assertThat(tokens).hasSize(100);
    }
}
