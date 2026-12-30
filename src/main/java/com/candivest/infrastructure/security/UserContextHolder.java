package com.candivest.infrastructure.security;

import com.candivest.domain.model.AuthUser;

import java.util.Optional;

// Mantem o usuario autenticado na requisicao HTTP atual sem poluir as assinaturas do motor financeiro.
public final class UserContextHolder {

    private static final ThreadLocal<AuthUser> CURRENT = new ThreadLocal<>();

    private UserContextHolder() {
    }

    public static void set(AuthUser user) {
        CURRENT.set(user);
    }

    public static Optional<AuthUser> get() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static long getUserIdOrDefault(long fallbackUserId) {
        AuthUser user = CURRENT.get();
        return user != null ? user.id() : fallbackUserId;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
