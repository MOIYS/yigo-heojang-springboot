package com.wallet.boot;

import static org.springframework.security.config.Customizer.withDefaults;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ErrorCode;
import com.wallet.member.mapper.MemberMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class ApiSecurityConfiguration {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> GUEST_POST_PATHS = Set.of("/api/recommendations", "/api/chat");
    private static final Set<String> PUBLIC_PATHS = Set.of(
        "/api/auth/login",
        "/api/auth/guest-login",
        "/api/auth/logout",
        "/api/auth/token",
        "/api/auth/signup",
        "/api/auth/signup/email-verifications",
        "/api/auth/signup/email-verifications/verify",
        "/api/auth/password/reset-link",
        "/api/auth/password/verify-code",
        "/api/auth/password/resets",
        "/api/terms"
    );

    @Bean
    SecurityFilterChain apiSecurityFilterChain(
        HttpSecurity http, JwtDecoder decoder, MemberMapper memberMapper, AuthenticationErrorWriter errors
    ) throws Exception {
        AuthenticationEntryPoint entryPoint =
            (request, response, exception) -> errors.write(response, authenticationError(exception));

        http.securityMatcher(ApiSecurityConfiguration::isApiRequest)
            .csrf(AbstractHttpConfigurer::disable)
            .cors(withDefaults())
            .headers(headers -> headers.httpStrictTransportSecurity(hsts -> hsts.disable()))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(ApiSecurityConfiguration::isPublicRequest).permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(server -> server
                .authenticationConverter(ApiSecurityConfiguration::readBearerToken)
                .authenticationEntryPoint(entryPoint)
                .jwt(jwt -> jwt.decoder(decoder)
                    .jwtAuthenticationConverter(token -> new JwtAuthenticationToken(token, List.of()))))
            .addFilterAfter(new MemberStatusFilter(memberMapper, errors), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    private static boolean isApiRequest(HttpServletRequest request) {
        String path = requestPath(request);
        return request.getDispatcherType() == DispatcherType.REQUEST
            && (path.equals("/api") || path.startsWith("/api/"));
    }

    private static boolean isPublicRequest(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod()) || PUBLIC_PATHS.contains(requestPath(request));
    }

    private static String requestPath(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }

    private static boolean isGuestAllowed(HttpServletRequest request) {
        return READ_METHODS.contains(request.getMethod())
            || ("POST".equals(request.getMethod()) && GUEST_POST_PATHS.contains(requestPath(request)));
    }

    private static Authentication readBearerToken(HttpServletRequest request) {
        if (isPublicRequest(request)) {
            return null;
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX) || header.length() == BEARER_PREFIX.length()) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length());
        return StringUtils.hasText(token) ? new BearerTokenAuthenticationToken(token) : null;
    }

    private static ErrorCode authenticationError(AuthenticationException exception) {
        if (exception.getCause() instanceof JwtValidationException validation
            && validation.getErrors().stream().anyMatch(error ->
                ErrorCode.ACCESS_TOKEN_EXPIRED.getCode().equals(error.getErrorCode()))) {
            return ErrorCode.ACCESS_TOKEN_EXPIRED;
        }
        return ErrorCode.ACCESS_TOKEN_INVALID;
    }

    private static final class MemberStatusFilter extends OncePerRequestFilter {
        private final MemberMapper memberMapper;
        private final AuthenticationErrorWriter errors;

        private MemberStatusFilter(MemberMapper memberMapper, AuthenticationErrorWriter errors) {
            this.memberMapper = memberMapper;
            this.errors = errors;
        }

        @Override
        protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain
        ) throws ServletException, IOException {
            SecurityContext context = SecurityContextHolder.getContext();
            if (!(context.getAuthentication() instanceof JwtAuthenticationToken jwt)) {
                chain.doFilter(request, response);
                return;
            }

            long memberId = Long.parseLong(jwt.getToken().getSubject());
            String status = memberMapper.findStatusById(memberId);
            if ("ACTIVE".equals(status)) {
                if (!isGuestAllowed(request) && memberMapper.isGuestById(memberId)) {
                    errors.write(response, ErrorCode.GUEST_READ_ONLY);
                    return;
                }
                var authentication = new JwtAuthenticationToken(jwt.getToken(), new AuthenticatedMember(memberId),
                    jwt.getAuthorities());
                authentication.setDetails(jwt.getDetails());
                context.setAuthentication(authentication);
                chain.doFilter(request, response);
                return;
            }

            ErrorCode errorCode = switch (status) {
                case null -> ErrorCode.MEMBER_NOT_FOUND;
                case "WITHDRAWN" -> ErrorCode.MEMBER_WITHDRAWN;
                default -> ErrorCode.MEMBER_SUSPENDED;
            };
            errors.write(response, errorCode);
        }
    }
}
