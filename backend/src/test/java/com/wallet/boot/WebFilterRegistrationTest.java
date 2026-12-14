package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.filter.CharacterEncodingFilter;

class WebFilterRegistrationTest {

    private final WebFilterConfiguration configuration = new WebFilterConfiguration();

    @Test
    void encodingFilterKeepsLegacyNameScopeDispatcherAndOrder() {
        CharacterEncodingFilter filter = configuration.encodingFilter();
        FilterRegistrationBean<CharacterEncodingFilter> registration =
            configuration.encodingFilterRegistration(filter);

        assertThat(filter.getEncoding()).isEqualTo("UTF-8");
        assertThat(filter.isForceRequestEncoding()).isTrue();
        assertThat(filter.isForceResponseEncoding()).isTrue();
        assertThat(registration.getFilter()).isSameAs(filter);
        assertThat(registration.getUrlPatterns()).containsExactly("/*");
        assertThat(registration.getOrder()).isEqualTo(WebFilterConfiguration.ENCODING_FILTER_ORDER);
    }

    @Test
    @DisplayName("보안 필터 체인은 인코딩 필터 다음에 API 경로에 등록된다")
    void securityFilterChainRegistration_runsAfterEncodingForApiRequests() {
        try (var context = new StaticWebApplicationContext()) {
            DelegatingFilterProxyRegistrationBean registration = configuration.securityFilterChainRegistration(context);

            assertThat(registration.getUrlPatterns()).containsExactly("/api/*");
            assertThat(registration.getOrder())
                .isEqualTo(WebFilterConfiguration.SECURITY_FILTER_ORDER)
                .isGreaterThan(WebFilterConfiguration.ENCODING_FILTER_ORDER);
        }
    }
}
