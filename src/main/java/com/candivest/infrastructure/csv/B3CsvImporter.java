package com.candivest.infrastructure.csv;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Importador inteligente B3 & Corretoras: suporta CSV/TSV e Excel (.xlsx/.xls) com deteccao automatica de colunas.
@Component
public class B3CsvImporter {

    private static final DateTimeFormatter BR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter BR_DATE_SHORT = DateTimeFormatter.ofPattern("dd/MM/yy");
    private static final DateTimeFormatter BR_DASH_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final Pattern EMBEDDED_TICKER = Pattern.compile("\\b([A-Z]{4}(?:3|4|5|6|11)F?)\\b");

    private static final Set<String> TICKER_ALIASES = Set.of(
            "ativo", "ticker", "codigo", "codigodenegociacao", "codnegociacao",
            "papel", "produto", "acao", "fii", "instrumento"
    );
    private static final Set<String> QTY_ALIASES = Set.of(
            "quantidade", "qtd", "qtde", "cotas", "quantidadedisponivel", "saldo"
    );
    private static final Set<String> PRICE_ALIASES = Set.of(
            "precounitario", "preco", "precomedio", "pm", "valorunitario",
            "cotacao", "precodefechamento", "customedio"
    );
    private static final Set<String> TOTAL_ALIASES = Set.of(
            "valor", "valordaoperacao", "valorliquido", "valortotal", "financeiro", "valoratualizado"
    );
    private static final Set<String> DATE_ALIASES = Set.of(
            "data", "datadonegocio", "datanegocio", "datapregao",
            "datadaoperacao", "dataliquidacao", "datamovimentacao", "dt"
    );
    private static final Set<String> OP_ALIASES = Set.of(
            "operacao", "tipodemovimentacao", "movimentacao", "tipooperacao", "natureza", "cv"
    );
    private static final Set<String> IO_ALIASES = Set.of("entradasaida");
    private static final Set<String> TYPE_ALIASES = Set.of("tipoativo", "classe", "categoria");
    private static final Set<String> FEES_ALIASES = Set.of(
            "taxas", "taxa", "corretagem", "custos", "emolumentos", "tarifas"
    );

    public record SmartImportPreview(
            String filename,
            String detectedFormat,
            List<String> detectedColumns,
            int totalRowsParsed,
            int skippedRows,
            List<String> warnings,
            List<TradeRecord> items
    ) {}

    public List<TradeRecord> parse(InputStream inputStream, String sourceLabel) {
        try {
            byte[] bytes = inputStream.readAllBytes();
            return parseSmart(bytes, sourceLabel).items();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Erro ao ler arquivo da B3: " + e.getMessage(), e);
        }
    }

    public List<TradeRecord> parseText(String csvText, String sourceLabel) {
        if (csvText == null || csvText.isBlank()) {
            return List.of();
        }
        List<List<String>> rows = readDelimitedRows(csvText);
        return parseGrid(rows, sourceLabel, "CSV").items();
    }

    public SmartImportPreview parseSmart(byte[] fileBytes, String filename) {
        String safeName = (filename == null || filename.isBlank()) ? "UPLOAD_B3" : filename.trim();
        if (fileBytes == null || fileBytes.length == 0) {
            return new SmartImportPreview(safeName, "Vazio", List.of(), 0, 0, List.of(), List.of());
        }

        String lowerName = safeName.toLowerCase(Locale.ROOT);
        boolean looksLikeExcel = lowerName.endsWith(".xlsx")
                || lowerName.endsWith(".xls")
                || isExcelMagicBytes(fileBytes);

        if (looksLikeExcel) {
            List<List<String>> rows = readExcelRows(fileBytes);
            return parseGrid(rows, safeName, lowerName.endsWith(".xls") ? "Planilha Excel (.xls)" : "Planilha Excel (.xlsx)");
        }

        String decoded = decodeTextSmart(fileBytes);
        char sep = detectDelimiter(decoded);
        String fmt = sep == '\t' ? "Texto Tabulado (.tsv)" : "Arquivo CSV (separador '" + sep + "')";
        List<List<String>> rows = readDelimitedRows(decoded, sep);
        return parseGrid(rows, safeName, fmt);
    }

    private SmartImportPreview parseGrid(List<List<String>> rows, String sourceLabel, String formatLabel) {
        if (rows.isEmpty()) {
            return new SmartImportPreview(sourceLabel, formatLabel, List.of(), 0, 0, List.of(), List.of());
        }

        ColumnMapping mapping = detectColumnMapping(rows);
        List<TradeRecord> records = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int skipped = 0;

        for (int r = mapping.dataStartRow(); r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (isRowBlank(row)) {
                continue;
            }

            try {
                Optional<TradeRecord> parsed = parseRow(row, mapping, sourceLabel);
                if (parsed.isPresent()) {
                    records.add(parsed.get());
                } else {
                    skipped++;
                }
            } catch (Exception e) {
                skipped++;
                if (warnings.size() < 4) {
                    warnings.add("Linha " + (r + 1) + " ignorada: " + e.getMessage());
                }
            }
        }

        return new SmartImportPreview(
                sourceLabel,
                formatLabel,
                mapping.summaryLabels(),
                records.size(),
                skipped,
                warnings,
                records
        );
    }

    private Optional<TradeRecord> parseRow(List<String> row, ColumnMapping m, String sourceLabel) {
        String rawProduct = cellAt(row, m.tickerCol());
        String ticker = extractTicker(rawProduct);
        if (ticker.isBlank() || !ticker.matches("^[A-Z]{4}\\d{1,2}$")) {
            return Optional.empty();
        }

        String rawOp = cellAt(row, m.opCol());
        String rawIo = cellAt(row, m.ioCol());
        Optional<OperationType> opOpt = resolveOperation(rawOp, rawIo);
        if (opOpt.isEmpty()) {
            return Optional.empty();
        }
        OperationType op = opOpt.get();

        BigDecimal qty = parseDecimal(cellAt(row, m.qtyCol()));
        if (qty.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }

        BigDecimal unitPrice = parseDecimal(cellAt(row, m.priceCol()));
        if (unitPrice.compareTo(BigDecimal.ZERO) <= 0 && m.totalCol() >= 0) {
            BigDecimal totalVal = parseDecimal(cellAt(row, m.totalCol()));
            if (totalVal.compareTo(BigDecimal.ZERO) > 0) {
                unitPrice = totalVal.divide(qty, 4, RoundingMode.HALF_UP);
            }
        }
        if (unitPrice.compareTo(BigDecimal.ZERO) < 0) {
            return Optional.empty();
        }

        BigDecimal fees = m.feesCol() >= 0 ? parseDecimal(cellAt(row, m.feesCol())).max(BigDecimal.ZERO) : BigDecimal.ZERO;
        LocalDate date = parseDateOrToday(cellAt(row, m.dateCol()));
        AssetType assetType = resolveAssetType(cellAt(row, m.typeCol()), ticker, rawProduct);

        return Optional.of(new TradeRecord(
                date,
                ticker,
                assetType,
                op,
                qty,
                unitPrice,
                fees,
                sourceLabel
        ));
    }

    private ColumnMapping detectColumnMapping(List<List<String>> rows) {
        int maxScan = Math.min(rows.size(), 15);
        for (int r = 0; r < maxScan; r++) {
            List<String> row = rows.get(r);
            int tickerCol = -1, qtyCol = -1, priceCol = -1, totalCol = -1;
            int dateCol = -1, opCol = -1, ioCol = -1, typeCol = -1, feesCol = -1;
            List<String> summary = new ArrayList<>();

            for (int c = 0; c < row.size(); c++) {
                String original = row.get(c) == null ? "" : row.get(c).trim();
                String key = normalizeHeaderKey(original);
                if (key.isEmpty()) continue;

                if (tickerCol < 0 && TICKER_ALIASES.contains(key)) {
                    tickerCol = c;
                    summary.add("Ativo -> " + original);
                } else if (qtyCol < 0 && QTY_ALIASES.contains(key)) {
                    qtyCol = c;
                    summary.add("Qtd -> " + original);
                } else if (priceCol < 0 && PRICE_ALIASES.contains(key)) {
                    priceCol = c;
                    summary.add("Preco -> " + original);
                } else if (totalCol < 0 && TOTAL_ALIASES.contains(key)) {
                    totalCol = c;
                    summary.add("Valor -> " + original);
                } else if (dateCol < 0 && DATE_ALIASES.contains(key)) {
                    dateCol = c;
                    summary.add("Data -> " + original);
                } else if (opCol < 0 && OP_ALIASES.contains(key)) {
                    opCol = c;
                    summary.add("Operacao -> " + original);
                } else if (ioCol < 0 && IO_ALIASES.contains(key)) {
                    ioCol = c;
                } else if (typeCol < 0 && TYPE_ALIASES.contains(key)) {
                    typeCol = c;
                    summary.add("Classe -> " + original);
                } else if (feesCol < 0 && FEES_ALIASES.contains(key)) {
                    feesCol = c;
                    summary.add("Taxas -> " + original);
                }
            }

            if (tickerCol >= 0 && (qtyCol >= 0 || priceCol >= 0 || totalCol >= 0)) {
                return new ColumnMapping(
                        r + 1, dateCol, tickerCol, typeCol, opCol, ioCol, qtyCol, priceCol, totalCol, feesCol, summary
                );
            }
        }

        // Fallback para formato posicional classico do CandInvest (com ou sem linha de cabecalho)
        List<String> first = rows.get(0);
        boolean firstIsData = first.size() >= 6 && !extractTicker(cellAt(first, 1)).isBlank();
        return new ColumnMapping(
                firstIsData ? 0 : 1,
                0, 1, 2, 3, -1, 4, 5, -1, 6,
                List.of("Formato padrao CandInvest (Data, Ativo, TipoAtivo, Operacao, Quantidade, PrecoUnitario, Taxas)")
        );
    }

    private static String extractTicker(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        Matcher m = EMBEDDED_TICKER.matcher(upper);
        if (m.find()) {
            return B3MarketDataClient.normalizeTicker(m.group(1));
        }
        String candidate = upper.contains(" - ") ? upper.substring(0, upper.indexOf(" - ")) : upper;
        return B3MarketDataClient.normalizeTicker(candidate);
    }

    private static Optional<OperationType> resolveOperation(String rawOp, String rawIo) {
        if (rawOp == null || rawOp.isBlank()) {
            return Optional.of(OperationType.COMPRA);
        }
        String key = normalizeHeaderKey(rawOp);
        String ioKey = normalizeHeaderKey(rawIo);

        try {
            return Optional.of(OperationType.valueOf(rawOp.trim().toUpperCase(Locale.ROOT)));
        } catch (Exception ignored) {
        }

        if (key.equals("c") || key.startsWith("compra")) {
            return Optional.of(OperationType.COMPRA);
        }
        if (key.equals("v") || key.startsWith("venda")) {
            return Optional.of(OperationType.VENDA);
        }
        if (key.contains("dividend") || key.contains("jurossobrecapital") || key.equals("jcp")
                || key.contains("rendimento") || key.contains("provento")) {
            return Optional.of(OperationType.PROVENTO);
        }
        if (key.contains("bonificacao")) {
            return Optional.of(OperationType.BONIFICACAO);
        }
        if (key.contains("desdobr") || key.contains("grupamento")) {
            return Optional.of(OperationType.DESDOBRAMENTO);
        }
        if (key.contains("subscricao") && !key.contains("naoexercid") && !key.contains("direito")) {
            return Optional.of(OperationType.SUBSCRICAO);
        }
        if (key.contains("transferencialiquidacao")) {
            return Optional.of(ioKey.startsWith("debit") ? OperationType.VENDA : OperationType.COMPRA);
        }
        return Optional.empty();
    }

    private static AssetType resolveAssetType(String rawType, String ticker, String rawProduct) {
        if (rawType != null && !rawType.isBlank()) {
            String upper = rawType.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
            try {
                return AssetType.valueOf(upper);
            } catch (Exception ignored) {
            }
            if (upper.contains("PAPEL") || upper.contains("CRI") || upper.contains("RECEB")) {
                return AssetType.FII_PAPEL;
            }
            if (upper.contains("FII") || upper.contains("TIJOLO") || upper.contains("IMOB")) {
                return AssetType.FII_TIJOLO;
            }
            if (upper.contains("ACAO") || upper.contains("ACOES") || upper.contains("ON") || upper.contains("PN")) {
                return AssetType.ACAO;
            }
        }
        return B3MarketDataClient.classifyAssetType(ticker, rawProduct);
    }

    private static LocalDate parseDateOrToday(String raw) {
        if (raw == null || raw.isBlank() || raw.trim().equals("-")) {
            return LocalDate.now();
        }
        String value = raw.trim();
        if (value.contains(" ")) {
            value = value.substring(0, value.indexOf(' ')).trim();
        }
        if (value.contains("/")) {
            String[] parts = value.split("/");
            if (parts.length == 3 && parts[2].length() == 2) {
                return LocalDate.parse(value, BR_DATE_SHORT);
            }
            return LocalDate.parse(value, BR_DATE);
        }
        if (value.matches("^\\d{2}-\\d{2}-\\d{4}$")) {
            return LocalDate.parse(value, BR_DASH_DATE);
        }
        return LocalDate.parse(value);
    }

    public static BigDecimal parseDecimal(String raw) {
        if (raw == null || raw.isBlank()) {
            return BigDecimal.ZERO;
        }
        String normalized = raw.replace("R$", "")
                .replace("\u00A0", "")
                .replace(" ", "")
                .trim();
        if (normalized.isEmpty() || normalized.equals("-") || normalized.equalsIgnoreCase("N/A")) {
            return BigDecimal.ZERO;
        }
        int lastComma = normalized.lastIndexOf(',');
        int lastDot = normalized.lastIndexOf('.');
        if (lastComma > lastDot) {
            normalized = normalized.replace(".", "").replace(",", ".");
        } else if (lastDot > lastComma && lastComma >= 0) {
            normalized = normalized.replace(",", "");
        }
        return new BigDecimal(normalized);
    }

    private List<List<String>> readExcelRows(byte[] bytes) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            DataFormatter formatter = new DataFormatter(Locale.forLanguageTag("pt-BR"));
            Sheet selectedSheet = null;
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet s = wb.getSheetAt(i);
                if (s != null && s.getPhysicalNumberOfRows() > 0) {
                    selectedSheet = s;
                    break;
                }
            }
            if (selectedSheet == null) {
                return List.of();
            }

            List<List<String>> rows = new ArrayList<>();
            int lastRow = selectedSheet.getLastRowNum();
            for (int r = selectedSheet.getFirstRowNum(); r <= lastRow; r++) {
                Row row = selectedSheet.getRow(r);
                if (row == null || row.getLastCellNum() <= 0) {
                    continue;
                }
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    cells.add(readExcelCell(row.getCell(c), formatter));
                }
                rows.add(cells);
            }
            return rows;
        } catch (Exception e) {
            throw new IllegalArgumentException("Nao foi possivel ler a planilha Excel: " + e.getMessage(), e);
        }
    }

    private static String readExcelCell(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA
                ? cell.getCachedFormulaResultType()
                : cell.getCellType();
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate().toString();
            }
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        if (type == CellType.STRING) {
            return cell.getStringCellValue().trim();
        }
        return formatter.formatCellValue(cell).trim();
    }

    private List<List<String>> readDelimitedRows(String text) {
        return readDelimitedRows(text, detectDelimiter(text));
    }

    private List<List<String>> readDelimitedRows(String text, char separator) {
        String cleaned = text.replace("\uFEFF", "");
        List<List<String>> rows = new ArrayList<>();
        try (CSVReader reader = new CSVReaderBuilder(new StringReader(cleaned))
                .withCSVParser(new CSVParserBuilder().withSeparator(separator).build())
                .build()) {
            String[] line;
            while ((line = reader.readNext()) != null) {
                List<String> row = new ArrayList<>(line.length);
                for (String cell : line) {
                    row.add(cell == null ? "" : cell.trim());
                }
                rows.add(row);
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("Erro ao ler CSV da B3: " + e.getMessage(), e);
        }
        return rows;
    }

    private static char detectDelimiter(String text) {
        String sample = text.replace("\uFEFF", "").lines()
                .filter(l -> !l.isBlank())
                .findFirst()
                .orElse("");
        int semis = countCharOutsideQuotes(sample, ';');
        int tabs = countCharOutsideQuotes(sample, '\t');
        int commas = countCharOutsideQuotes(sample, ',');
        if (tabs > semis && tabs > commas) return '\t';
        if (semis >= commas && semis > 0) return ';';
        return ',';
    }

    private static int countCharOutsideQuotes(String line, char target) {
        boolean inQuotes = false;
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (!inQuotes && ch == target) {
                count++;
            }
        }
        return count;
    }

    private static String decodeTextSmart(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (Exception ignored) {
            return new String(bytes, Charset.forName("windows-1252"));
        }
    }

    private static boolean isExcelMagicBytes(byte[] b) {
        if (b.length < 4) return false;
        boolean isZipXlsx = (b[0] == 0x50 && b[1] == 0x4B && b[2] == 0x03 && b[3] == 0x04);
        boolean isOleXls = ((b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0);
        return isZipXlsx || isOleXls;
    }

    private static String normalizeHeaderKey(String raw) {
        if (raw == null) return "";
        String decomposed = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]", "");
    }

    private static String cellAt(List<String> row, int col) {
        if (col < 0 || col >= row.size() || row.get(col) == null) {
            return "";
        }
        return row.get(col).trim();
    }

    private static boolean isRowBlank(List<String> row) {
        for (String s : row) {
            if (s != null && !s.isBlank()) return false;
        }
        return true;
    }

    private record ColumnMapping(
            int dataStartRow,
            int dateCol,
            int tickerCol,
            int typeCol,
            int opCol,
            int ioCol,
            int qtyCol,
            int priceCol,
            int totalCol,
            int feesCol,
            List<String> summaryLabels
    ) {}
}
