package com.wallet.boot;

import java.io.IOException;
import java.util.EnumSet;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.CharacterEncodingFilter;
import org.springframework.web.filter.DelegatingFilterProxy;

/** 기존 필터 이름, 순서와 URL 매핑을 유지하는 서블릿 필터 등록. */
@Configuration(proxyBeanMethods = false)
public class WebFilterConfiguration {

    static final int ENCODING_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE;
    static final int SECURITY_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 1;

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

    @Bean
    DelegatingFilterProxyRegistrationBean securityFilterChainRegistration(WebApplicationContext context) {
        var registration = new DelegatingFilterProxyRegistrationBean("springSecurityFilterChain") {
            @Override
            public DelegatingFilterProxy getFilter() {
                return new ApiSecurityDelegatingFilterProxy(getTargetBeanName(), context);
            }
        };
        registration.addUrlPatterns("/api/*");
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST));
        registration.setOrder(SECURITY_FILTER_ORDER);
        return registration;
    }

    private static final class ApiSecurityDelegatingFilterProxy extends DelegatingFilterProxy {
        private ApiSecurityDelegatingFilterProxy(String targetBeanName, WebApplicationContext context) {
            super(targetBeanName, context);
        }

        @Override
        protected void initFilterBean() {
            // 서블릿 초기화 중에는 보안 체인을 생성하지 않는다.
        }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws ServletException, IOException {
            // Tomcat이 기존 OPTIONS Allow 헤더를 계산하도록 원래 요청을 전달한다.
            if (request instanceof HttpServletRequest httpRequest && "OPTIONS".equalsIgnoreCase(httpRequest.getMethod())) {
                chain.doFilter(request, response);
                return;
            }
            super.doFilter(request, response, chain);
        }
    }
}
