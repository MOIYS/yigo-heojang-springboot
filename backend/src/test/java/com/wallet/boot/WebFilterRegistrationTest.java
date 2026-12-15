package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.web.filter.CharacterEncodingFilter;

class WebFilterRegistrationTest {

    private final WebFilterConfiguration configuration = new WebFilterConfiguration();

    @Test
    @DisplayName("인코딩 필터는 UTF-8 강제 적용과 전체 경로(/*), 지정된 실행 순서를 유지한다")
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
}
