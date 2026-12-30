package com.candivest.domain.model;

public record AuthUser(
        long id,
        String name,
        String login,
        String createdAt
) {
}
