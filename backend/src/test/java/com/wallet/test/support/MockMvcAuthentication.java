package com.wallet.test.support;

import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;

import com.wallet.auth.security.AuthenticatedMember;

public final class MockMvcAuthentication {
    private MockMvcAuthentication() {
    }

    public static ResultActions performAsMember(MockMvc mockMvc, long memberId, RequestBuilder request)
        throws Exception {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new AuthenticatedMember(memberId), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            return mockMvc.perform(request);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
