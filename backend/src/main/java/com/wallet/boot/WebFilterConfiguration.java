package com.wallet.boot;

import java.util.EnumSet;

import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.CharacterEncodingFilter;

/** 기존 문자 인코딩 필터의 등록 설정을 유지한다. */
@Configuration(proxyBeanMethods = false)
public class WebFilterConfiguration {

    static final int ENCODING_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE;

    @Bean("encodingFilter")
    CharacterEncodingFilter encodingFilter() {
        CharacterEncodingFilter filter = new CharacterEncodingFilter();
        filter.setEncoding("UTF-8");
        filter.setForceRequestEncoding(true);
        filter.setForceResponseEncoding(true);
        return filter;
    }

    @Bean
    FilterRegistrationBean<CharacterEncodingFilter> encodingFilterRegistration(
        @Qualifier("encodingFilter") CharacterEncodingFilter encodingFilter
    ) {
        FilterRegistrationBean<CharacterEncodingFilter> registration =
            new FilterRegistrationBean<>(encodingFilter);
        registration.setName("encodingFilter");
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST));
        registration.setOrder(ENCODING_FILTER_ORDER);
        return registration;
    }
}
