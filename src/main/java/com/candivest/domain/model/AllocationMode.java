package com.candivest.domain.model;

import java.util.Locale;

public enum AllocationMode {
    TESE_AUTO,
    METAS_USUARIO,
    HIBRIDO;

    public static AllocationMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return TESE_AUTO;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return AllocationMode.valueOf(norm);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "modoAlocacao invalido: " + raw + " (use TESE_AUTO, METAS_USUARIO ou HIBRIDO).");
        }
    }
}
