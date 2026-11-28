package com.finsure.common.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;

/**
 * Client metadata of the current request. Relies on server.forward-headers-strategy
 * for correct addresses behind a reverse proxy.
 */
public record ClientInfo(String ipAddress, String userAgent) {

    private static final int MAX_UA = 500;

    public static ClientInfo from(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        if (ua != null && ua.length() > MAX_UA) {
            ua = ua.substring(0, MAX_UA);
        }
        return new ClientInfo(request.getRemoteAddr(), ua);
    }

    public static ClientInfo current() {
        return currentRequest().map(ClientInfo::from).orElse(new ClientInfo(null, null));
    }

    public static Optional<HttpServletRequest> currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return Optional.of(attrs.getRequest());
        }
        return Optional.empty();
    }
}
