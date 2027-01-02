package com.candivest.infrastructure.security;

import com.candivest.application.AuthService;
import com.candivest.domain.model.AuthUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;

@Component
public class AuthFilter extends OncePerRequestFilter {

    public static final String ZE_TOKEN_HEADER = "X-Ze-Token";

    private static final Set<String> LOOPBACK_ADDRS = Set.of(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost"
    );

    private final AuthService authService;
    private final String zeBridgeToken;
    private final String zeBridgeUserLogin;

    public AuthFilter(
            AuthService authService,
            @Value("${candivest.ze-bridge.token:}") String zeBridgeToken,
            @Value("${candivest.ze-bridge.primary-user-login:}") String zeBridgeUserLogin
    ) {
        this.authService = authService;
        this.zeBridgeToken = zeBridgeToken == null ? "" : zeBridgeToken.trim();
        this.zeBridgeUserLogin = zeBridgeUserLogin == null ? "" : zeBridgeUserLogin.trim();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            Optional<AuthUser> userOpt = authService.authenticateToken(extractSessionToken(request));
            if (userOpt.isEmpty() && isLocalhostRequest(request)) {
                userOpt = authService.authenticateLocalBridge(
                        request.getHeader(ZE_TOKEN_HEADER),
                        zeBridgeToken,
                        zeBridgeUserLogin
                );
            }
            userOpt.ifPresent(UserContextHolder::set);

            String path = request.getRequestURI();
            boolean isPublicApi = path.equals("/api/health") || path.startsWith("/api/auth/");
            boolean isProtectedApi = path.startsWith("/api/") && !isPublicApi;

            if (isProtectedApi && userOpt.isEmpty()) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json");
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write(
                        "{\"status\":\"NAO_AUTENTICADO\",\"message\":\"Sessao expirada ou nao autenticada. Faca login para acessar sua carteira.\"}"
                );
                return;
            }

            filterChain.doFilter(request, response);
        } finally {
            UserContextHolder.clear();
        }
    }

    public static boolean isLocalhostRequest(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (remoteAddr == null || !LOOPBACK_ADDRS.contains(remoteAddr.trim().toLowerCase())) {
            return false;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String firstHop = forwardedFor.split(",")[0].trim().toLowerCase();
            return LOOPBACK_ADDRS.contains(firstHop);
        }
        return true;
    }

    public static String extractSessionToken(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (AuthService.SESSION_COOKIE_NAME.equals(cookie.getName())
                        && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return cookie.getValue();
                }
            }
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return authHeader.substring(7).trim();
        }
        return null;
    }
}
