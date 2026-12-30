package com.candivest;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import com.candivest.infrastructure.csv.B3CsvImporter;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class B3CsvImporterTest {

    private final B3CsvImporter importer = new B3CsvImporter();

    @Test
    void deveImportarCsvFormatoBrasileiroComMoedaEVirgula() {
        String csv = """
                Data;Ativo;TipoAtivo;Operacao;Quantidade;PrecoUnitario;Taxas
                15/01/2026;BBAS3;ACAO;COMPRA;50;R$ 21,40;R$ 3,20
                14/12/2026;MXRF11;FII_PAPEL;PROVENTO;180;R$ 1,19;R$ 0,00
                """;

        List<TradeRecord> trades = importer.parseText(csv, "TEST");

        assertThat(trades).hasSize(2);
        assertThat(trades.get(0).ticker()).isEqualTo("BBAS3");
        assertThat(trades.get(0).unitPrice()).isEqualByComparingTo("21.40");
        assertThat(trades.get(0).fees()).isEqualByComparingTo("3.20");
        assertThat(trades.get(1).operationType()).isEqualTo(OperationType.PROVENTO);
    }

    @Test
    void deveDetectarAutomaticamenteColunasDeExtratoNegociacaoB3ECodigoFracionario() {
        String b3Negociacao = """
                Data do Negócio;Tipo de Movimentação;Mercado;Instituição;Código de Negociação;Quantidade;Preço;Valor
                18/03/2026;Compra;Fracionario;XP INVESTIMENTOS;PETR4F;35;R$ 36,80;R$ 1.288,00
                20/03/2026;Compra;Mercado a Vista;BTG PACTUAL;MXRF11;120;R$ 9,45;R$ 1.134,00
                """;

        B3CsvImporter.SmartImportPreview preview = importer.parseSmart(
                b3Negociacao.getBytes(StandardCharsets.UTF_8),
                "negociacao-b3.csv"
        );

        assertThat(preview.totalRowsParsed()).isEqualTo(2);
        assertThat(preview.items().get(0).ticker()).isEqualTo("PETR4");
        assertThat(preview.items().get(0).assetType()).isEqualTo(AssetType.ACAO);
        assertThat(preview.items().get(0).operationType()).isEqualTo(OperationType.COMPRA);
        assertThat(preview.items().get(0).quantity()).isEqualByComparingTo("35");
        assertThat(preview.items().get(0).unitPrice()).isEqualByComparingTo("36.80");
        assertThat(preview.items().get(1).ticker()).isEqualTo("MXRF11");
        assertThat(preview.items().get(1).assetType().isFii()).isTrue();
    }

    @Test
    void deveImportarPlanilhaExcelXlsxComDeteccaoAutomaticaDeColunas() throws Exception {
        byte[] xlsxBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet sheet = wb.createSheet("Posicao");
            XSSFRow header = sheet.createRow(0);
            header.createCell(0).setCellValue("Produto");
            header.createCell(1).setCellValue("Quantidade");
            header.createCell(2).setCellValue("Preço Médio");

            XSSFRow r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("ITUB4 - ITAUUNIBANCO PN");
            r1.createCell(1).setCellValue(80);
            r1.createCell(2).setCellValue(31.25);

            wb.write(out);
            xlsxBytes = out.toByteArray();
        }

        B3CsvImporter.SmartImportPreview preview = importer.parseSmart(xlsxBytes, "carteira-corretora.xlsx");

        assertThat(preview.detectedFormat()).contains("Excel");
        assertThat(preview.totalRowsParsed()).isEqualTo(1);
        assertThat(preview.items().get(0).ticker()).isEqualTo("ITUB4");
        assertThat(preview.items().get(0).quantity()).isEqualByComparingTo("80");
        assertThat(preview.items().get(0).unitPrice()).isEqualByComparingTo("31.25");
    }
}
