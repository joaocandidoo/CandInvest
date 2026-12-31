package com.candivest.domain.model;

import java.time.LocalDate;
import java.util.Locale;

public enum HistoryPeriod {
    D7("7D"),
    M1("1M"),
    M3("3M"),
    M6("6M"),
    YTD("YTD"),
    A1("1A"),
    A2("2A"),
    A5("5A"),
    A10("10A"),
    MAX("MAX");

    private final String code;

    HistoryPeriod(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public LocalDate startDate(LocalDate today) {
        return switch (this) {
            case D7 -> today.minusDays(7);
            case M1 -> today.minusMonths(1);
            case M3 -> today.minusMonths(3);
            case M6 -> today.minusMonths(6);
            case YTD -> LocalDate.of(today.getYear(), 1, 1);
            case A1 -> today.minusYears(1);
            case A2 -> today.minusYears(2);
            case A5 -> today.minusYears(5);
            case A10 -> today.minusYears(10);
            case MAX -> LocalDate.of(1990, 1, 1);
        };
    }

    public static HistoryPeriod parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return A1;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        for (HistoryPeriod p : values()) {
            if (p.code.equals(norm) || p.name().equals(norm)) {
                return p;
            }
        }
        if (norm.equals("1Y")) return A1;
        if (norm.equals("2Y")) return A2;
        if (norm.equals("5Y")) return A5;
        if (norm.equals("10Y")) return A10;
        if (norm.equals("MÁX")) return MAX;
        throw new IllegalArgumentException(
                "periodo invalido: " + raw + " (use 7D, 1M, 3M, 6M, YTD, 1A, 2A, 5A, 10A ou MAX).");
    }
}
