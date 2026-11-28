package com.finsure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.ApiResponse;
import com.finsure.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * JSON 401/403 responses for errors raised inside the Spring Security filter chain.
 */
@Component
@RequiredArgsConstructor
public class JsonSecurityErrorHandlers {

    private final ObjectMapper objectMapper;

    public AuthenticationEntryPoint entryPoint() {
        return (request, response, ex) -> write(response, HttpServletResponse.SC_UNAUTHORIZED,
                "UNAUTHENTICATED", "Authentication required");
    }

    public AccessDeniedHandler accessDeniedHandler() {
        return (request, response, ex) -> write(response, HttpServletResponse.SC_FORBIDDEN,
                "FORBIDDEN", "You do not have permission to perform this action");
    }

    private void write(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiError error = new ApiError(code, message, List.of(), MDC.get(RequestIdFilter.MDC_KEY));
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(error));
    }
}
