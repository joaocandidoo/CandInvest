package com.candivest.application;

import com.candivest.domain.model.AuthUser;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import com.candivest.infrastructure.persistence.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

@Service
public class AuthService {

    public static final String SESSION_COOKIE_NAME = "CANDIVEST_SESSION";
    public static final Duration SESSION_DURATION = Duration.ofDays(7);

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(UserRepository userRepository, DatabaseMigrationService migrationService) {
        this.userRepository = userRepository;
        this.passwordEncoder = migrationService.passwordEncoder();
    }

    public record AuthSessionResult(AuthUser user, String rawToken) {}

    public AuthSessionResult register(String name, String login, String rawPassword) {
        String cleanName = name == null ? "" : name.trim();
        String cleanLogin = login == null ? "" : login.trim().toLowerCase();
        String pass = rawPassword == null ? "" : rawPassword;

        if (cleanName.length() < 2) {
            throw new IllegalArgumentException("Informe seu nome (pelo menos 2 caracteres).");
        }
        if (cleanLogin.length() < 3 || cleanLogin.contains(" ")) {
            throw new IllegalArgumentException("Informe um e-mail ou nome de usuario valido (sem espacos, min. 3 caracteres).");
        }
        if (pass.length() < 6) {
            throw new IllegalArgumentException("A senha deve ter pelo menos 6 caracteres.");
        }
        if (userRepository.findByLogin(cleanLogin).isPresent()) {
            throw new IllegalArgumentException("Este e-mail ou usuario ja esta cadastrado.");
        }

        String hash = passwordEncoder.encode(pass);
        AuthUser created = userRepository.create(cleanName, cleanLogin, hash);
        return issueSession(created);
    }

    public AuthSessionResult login(String login, String rawPassword) {
        String cleanLogin = login == null ? "" : login.trim().toLowerCase();
        String pass = rawPassword == null ? "" : rawPassword;

        if (cleanLogin.isBlank() || pass.isBlank()) {
            throw new IllegalArgumentException("Informe seu login e senha.");
        }

        UserRepository.StoredUser stored = userRepository.findByLogin(cleanLogin)
                .orElseThrow(() -> new IllegalArgumentException("Credenciais invalidas. Verifique seu login e senha."));

        if (!passwordEncoder.matches(pass, stored.passwordHash())) {
            throw new IllegalArgumentException("Credenciais invalidas. Verifique seu login e senha.");
        }

        return issueSession(stored.toPublicUser());
    }

    public Optional<AuthUser> authenticateToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findUserByValidSession(sha256(rawToken.trim()), Instant.now());
    }

    public Optional<AuthUser> authenticateLocalBridge(
            String providedToken,
            String expectedToken,
            String preferredLogin
    ) {
        if (providedToken == null || providedToken.isBlank()
                || expectedToken == null || expectedToken.isBlank()) {
            return Optional.empty();
        }
        byte[] providedBytes = providedToken.trim().getBytes(StandardCharsets.UTF_8);
        byte[] expectedBytes = expectedToken.trim().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(providedBytes, expectedBytes)) {
            return Optional.empty();
        }
        return userRepository.findPrimaryUser(preferredLogin);
    }

    public void logout(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) {
            userRepository.deleteSession(sha256(rawToken.trim()));
        }
    }

    private AuthSessionResult issueSession(AuthUser user) {
        Instant now = Instant.now();
        userRepository.deleteExpiredSessions(now);

        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String tokenHash = sha256(rawToken);

        userRepository.saveSession(tokenHash, user.id(), now, now.plus(SESSION_DURATION));
        return new AuthSessionResult(user, rawToken);
    }

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao gerar hash de sessao.", e);
        }
    }
}
