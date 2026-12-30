package com.candivest.interfaces.rest;

import com.candivest.application.AuthService;
import com.candivest.domain.model.AuthUser;
import com.candivest.infrastructure.security.AuthFilter;
import com.candivest.infrastructure.security.UserContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record RegisterRequest(String name, String login, String password) {}
    public record LoginRequest(String login, String password) {}

    @GetMapping("/me")
    public Map<String, Object> currentUser() {
        Optional<AuthUser> user = UserContextHolder.get();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", user.isPresent());
        body.put("user", user.orElse(null));
        return body;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody RegisterRequest request) {
        try {
            AuthService.AuthSessionResult session = authService.register(
                    request.name(), request.login(), request.password()
            );
            return buildSessionResponse(session, "Conta criada com sucesso! Bem-vindo ao CandInvest.");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest request) {
        try {
            AuthService.AuthSessionResult session = authService.login(request.login(), request.password());
            return buildSessionResponse(session, "Login realizado com sucesso.");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(401).body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpServletRequest request) {
        String token = AuthFilter.extractSessionToken(request);
        authService.logout(token);

        ResponseCookie clearCookie = ResponseCookie.from(AuthService.SESSION_COOKIE_NAME, "")
                .httpOnly(true)
                .path("/")
                .sameSite("Lax")
                .maxAge(Duration.ZERO)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .body(Map.of("status", "OK", "message", "Sessao encerrada com seguranca."));
    }

    private ResponseEntity<Map<String, Object>> buildSessionResponse(
            AuthService.AuthSessionResult session,
            String message
    ) {
        ResponseCookie cookie = ResponseCookie.from(AuthService.SESSION_COOKIE_NAME, session.rawToken())
                .httpOnly(true)
                .path("/")
                .sameSite("Lax")
                .maxAge(AuthService.SESSION_DURATION)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(Map.of(
                        "status", "OK",
                        "authenticated", true,
                        "user", session.user(),
                        "message", message
                ));
    }
}
