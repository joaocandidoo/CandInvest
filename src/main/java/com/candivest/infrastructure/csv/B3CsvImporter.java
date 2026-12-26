package com.candivest.infrastructure.csv;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

// Le extratos da B3 em formato brasileiro (separador ; ou ,, datas dd/MM/yyyy e valores em R$).
@Component
public class B3CsvImporter {

    private static final DateTimeFormatter BR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public List<TradeRecord> parse(InputStream inputStream, String sourceLabel) {
        String raw = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))
                .lines()
                .collect(Collectors.joining("\n"));
        return parseText(raw, sourceLabel);
    }

    public List<TradeRecord> parseText(String csvText, String sourceLabel) {
        if (csvText == null || csvText.isBlank()) {
            return List.of();
        }

        String cleaned = csvText.replace("\uFEFF", "");
        String firstLine = cleaned.lines().findFirst().orElse("");
        char separator = firstLine.contains(";") ? ';' : ',';

        List<TradeRecord> records = new ArrayList<>();
        try (CSVReader reader = new CSVReaderBuilder(new StringReader(cleaned))
                .withCSVParser(new CSVParserBuilder().withSeparator(separator).build())
                .withSkipLines(1)
                .build()) {

            String[] row;
            while ((row = reader.readNext()) != null) {
                if (row.length < 6 || row[0].isBlank() || row[1].isBlank()) {
                    continue;
                }
                records.add(new TradeRecord(
                        parseDate(row[0]),
                        row[1].trim().toUpperCase(),
                        AssetType.valueOf(row[2].trim().toUpperCase()),
                        OperationType.valueOf(row[3].trim().toUpperCase()),
                        parseDecimal(row[4]),
                        parseDecimal(row[5]),
                        row.length > 6 ? parseDecimal(row[6]) : BigDecimal.ZERO,
                        sourceLabel
                ));
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("Erro ao ler CSV da B3: " + e.getMessage(), e);
        }

        return records;
    }

    private LocalDate parseDate(String raw) {
        String value = raw.trim();
        return value.contains("/") ? LocalDate.parse(value, BR_DATE) : LocalDate.parse(value);
    }

    private BigDecimal parseDecimal(String raw) {
        if (raw == null || raw.isBlank()) {
            return BigDecimal.ZERO;
        }
        String normalized = raw.replace("R$", "").replace(" ", "").trim();
        if (normalized.contains(",")) {
            normalized = normalized.replace(".", "").replace(",", ".");
        }
        return new BigDecimal(normalized);
    }
}
