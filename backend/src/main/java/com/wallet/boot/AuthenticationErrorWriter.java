package com.wallet.boot;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.wallet.common.ApiResponse;
import com.wallet.common.ErrorCode;

@Component
class AuthenticationErrorWriter {
    private final JsonMapper jsonMapper;
    private final String allowedOrigin;

    AuthenticationErrorWriter(
        JsonMapper jsonMapper,
        @Value("${app.cors.allowed-origin:http://localhost:5173}") String allowedOrigin
    ) {
        this.jsonMapper = jsonMapper;
        this.allowedOrigin = allowedOrigin;
    }

    void write(HttpServletRequest request, HttpServletResponse response, ErrorCode errorCode) throws IOException {
        if (allowedOrigin.equals(request.getHeader(HttpHeaders.ORIGIN))) {
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, allowedOrigin);
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
            response.setHeader(HttpHeaders.VARY, "Origin");
        }
        response.setStatus(errorCode.getStatus().value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(jsonMapper.writeValueAsString(ApiResponse.error(errorCode)));
    }
}
