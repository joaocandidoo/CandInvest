package com.candivest;

import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import com.candivest.infrastructure.csv.B3CsvImporter;
import org.junit.jupiter.api.Test;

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
}
