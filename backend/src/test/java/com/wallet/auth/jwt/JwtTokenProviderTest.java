package com.wallet.auth.jwt;

import java.util.Properties;

import com.wallet.member.domain.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtTokenProviderTest {
    private static final String TEST_ACCESS_TOKEN_SECRET =
        "test-only-access-token-secret-value-32-bytes-minimum";

    private final JwtTokenProvider jwtTokenProvider = new JwtTokenProvider(TEST_ACCESS_TOKEN_SECRET);

    @Test
    @DisplayName("JWT 설정 실패 - Access Token Secret이 없으면 컨텍스트 로딩에 실패한다")
    void contextFailsWhenAccessSecretMissing() {
        Properties properties = new Properties();

        assertThatThrownBy(() -> refreshContext(properties))
            .hasStackTraceContaining("JWT_ACCESS_TOKEN_SECRET");
    }

    @Test
    @DisplayName("JWT 설정 성공 - Access Token Secret을 주입하면 컨텍스트가 로드되고 토큰을 검증한다")
    void contextLoadsWhenAccessTokenSecretInjected() {
        Properties properties = new Properties();
        properties.setProperty("JWT_ACCESS_TOKEN_SECRET", TEST_ACCESS_TOKEN_SECRET);

        try (AnnotationConfigApplicationContext context = createContext(properties)) {
            context.refresh();
            JwtTokenProvider provider = context.getBean(JwtTokenProvider.class);

            String accessToken = provider.createAccessToken(createMember());

            assertThat(provider.validateAccessToken(accessToken)).isTrue();
        }
    }

    @Test
    @DisplayName("Access Token 생성 - 정상 회원 정보로 JWT를 생성한다")
    void createAccessToken_success() {
        // given
        Member member = createMember();

        // when
        String token = jwtTokenProvider.createAccessToken(member);

        // then
        assertThat(token).isNotNull();
        assertThat(token).isNotBlank();
        assertThat(token.split("\\.")).hasSize(3);
    }

    @Test
    @DisplayName("회원 ID 추출 - 생성된 토큰에서 memberId를 추출한다")
    void getMemberId_success() {
        // given
        Member member = createMember();
        String token = jwtTokenProvider.createAccessToken(member);

        // when
        Long memberId = jwtTokenProvider.getMemberId(token);

        // then
        assertThat(memberId).isEqualTo(1L);
    }

    @Test
    @DisplayName("토큰 유효시간 조회 - 기존 Access Token과 Refresh Token 만료 시간이 반환된다")
    void getTokenValidityInSeconds_success() {
        // when
        long expiresIn = jwtTokenProvider.getAccessTokenValidityInSeconds();

        // then
        assertThat(expiresIn).isGreaterThan(0);
        assertThat(jwtTokenProvider.getRefreshTokenValidityInSeconds()).isEqualTo(60L * 60L * 12L);
    }

    @Test
    @DisplayName("잘못된 토큰 검증 - 잘못된 JWT이면 예외가 발생한다")
    void getMemberId_fail_whenInvalidToken() {
        // given
        String invalidToken = "invalid.jwt.token";

        // when & then
        assertThrows(
            RuntimeException.class,
            () -> jwtTokenProvider.getMemberId(invalidToken)
        );
    }

    private Member createMember() {
        Member member = new Member();

        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "email", "user@example.com");
        ReflectionTestUtils.setField(member, "name", "이재혁");
        ReflectionTestUtils.setField(member, "memberStatus", "ACTIVE");
        return member;
    }

    private void refreshContext(Properties properties) {
        try (AnnotationConfigApplicationContext context = createContext(properties)) {
            context.refresh();
        }
    }

    private AnnotationConfigApplicationContext createContext(Properties properties) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.setEnvironment(new MockEnvironment());   // 추가: 컨텍스트 환경 교체
        context.registerBean(
            PropertySourcesPlaceholderConfigurer.class,
            () -> {
                PropertySourcesPlaceholderConfigurer configurer =
                    new PropertySourcesPlaceholderConfigurer();
                configurer.setProperties(properties);    // setEnvironment 줄은 제거
                return configurer;
            }
        );
        context.register(JwtTokenProvider.class);
        return context;
    }
}
