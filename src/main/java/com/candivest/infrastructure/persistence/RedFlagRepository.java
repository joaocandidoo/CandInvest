package com.candivest.infrastructure.persistence;

import com.candivest.domain.config.AiProperties;
import com.candivest.domain.model.QualitativeRedFlags;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class RedFlagRepository {

    private final JdbcTemplate jdbc;
    private final AiProperties aiProperties;

    public RedFlagRepository(JdbcTemplate jdbc, AiProperties aiProperties) {
        this.jdbc = jdbc;
        this.aiProperties = aiProperties;
    }

    public void upsert(QualitativeRedFlags flags) {
        jdbc.update(
                """
                INSERT INTO qualitative_red_flags (
                    ticker, credit_or_tenant_noul, credit_or_tenant_confidence,
                    regulatory_or_provision_noul, regulatory_or_provision_confidence,
                    dilution_or_nonrecurring_noul, dilution_or_nonrecurring_confidence,
                    source_document, model, evaluated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(ticker) DO UPDATE SET
                    credit_or_tenant_noul = excluded.credit_or_tenant_noul,
                    credit_or_tenant_confidence = excluded.credit_or_tenant_confidence,
                    regulatory_or_provision_noul = excluded.regulatory_or_provision_noul,
                    regulatory_or_provision_confidence = excluded.regulatory_or_provision_confidence,
                    dilution_or_nonrecurring_noul = excluded.dilution_or_nonrecurring_noul,
                    dilution_or_nonrecurring_confidence = excluded.dilution_or_nonrecurring_confidence,
                    source_document = excluded.source_document,
                    model = excluded.model,
                    evaluated_at = excluded.evaluated_at
                """,
                flags.ticker().toUpperCase(),
                flags.creditOrTenantRisk().noulProbability(),
                flags.creditOrTenantRisk().confidence(),
                flags.regulatoryOrProvisionRisk().noulProbability(),
                flags.regulatoryOrProvisionRisk().confidence(),
                flags.dilutionOrNonRecurringDy().noulProbability(),
                flags.dilutionOrNonRecurringDy().confidence(),
                flags.sourceDocument(),
                flags.model(),
                flags.evaluatedAt()
        );
    }

    public Optional<QualitativeRedFlags> findByTicker(String ticker) {
        double threshold = aiProperties.redFlagThreshold();
        var rows = jdbc.query(
                "SELECT * FROM qualitative_red_flags WHERE ticker = ?",
                (rs, i) -> {
                    double cNoul = rs.getDouble("credit_or_tenant_noul");
                    double rNoul = rs.getDouble("regulatory_or_provision_noul");
                    double dNoul = rs.getDouble("dilution_or_nonrecurring_noul");
                    return new QualitativeRedFlags(
                            rs.getString("ticker"),
                            new QualitativeRedFlags.RedFlagItem(
                                    "Inadimplencia relevante ou concentracao em CRIs/inquilinos",
                                    cNoul, rs.getDouble("credit_or_tenant_confidence"), cNoul >= threshold
                            ),
                            new QualitativeRedFlags.RedFlagItem(
                                    "Risco regulatorio, concessao ou provisao extraordinaria",
                                    rNoul, rs.getDouble("regulatory_or_provision_confidence"), rNoul >= threshold
                            ),
                            new QualitativeRedFlags.RedFlagItem(
                                    "Diluicao recorrente ou dividendo nao recorrente no DY",
                                    dNoul, rs.getDouble("dilution_or_nonrecurring_confidence"), dNoul >= threshold
                            ),
                            rs.getString("source_document"),
                            rs.getString("model"),
                            rs.getString("evaluated_at")
                    );
                },
                ticker.toUpperCase()
        );
        return rows.stream().findFirst();
    }
}
