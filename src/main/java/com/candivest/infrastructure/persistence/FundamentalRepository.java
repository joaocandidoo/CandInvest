package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class FundamentalRepository {

    private final JdbcTemplate jdbc;

    public FundamentalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int count() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM asset_fundamentals", Integer.class);
        return total == null ? 0 : total;
    }

    public void upsertAll(List<AssetFundamentals> items) {
        String sql = """
                INSERT INTO asset_fundamentals (
                    ticker, name, asset_type, sector, financial_sector, cyclical, understands_business,
                    reference_price, book_value_per_share, eps, avg_dividend_per_share, dividend_yield_12m,
                    roe, roe_5y_avg, net_debt_to_ebitda, current_ratio, payout_ratio,
                    payout_above_100_two_years, loss_in_two_of_last_three_years, negative_ocf_with_positive_profit,
                    recurring_dilution, piotroski_score, altman_z_double_prime, daily_liquidity,
                    vacancy_rate, largest_tenant_share, target_weight, catalysts, risks, data_source, updated_at, missing_fields, moeda
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(ticker) DO UPDATE SET
                    name = excluded.name,
                    reference_price = excluded.reference_price,
                    book_value_per_share = excluded.book_value_per_share,
                    eps = excluded.eps,
                    avg_dividend_per_share = excluded.avg_dividend_per_share,
                    dividend_yield_12m = excluded.dividend_yield_12m,
                    roe = excluded.roe,
                    roe_5y_avg = excluded.roe_5y_avg,
                    net_debt_to_ebitda = excluded.net_debt_to_ebitda,
                    current_ratio = excluded.current_ratio,
                    payout_ratio = excluded.payout_ratio,
                    catalysts = excluded.catalysts,
                    risks = excluded.risks,
                    data_source = excluded.data_source,
                    updated_at = excluded.updated_at,
                    missing_fields = excluded.missing_fields,
                    moeda = excluded.moeda
                """;
        for (AssetFundamentals a : items) {
            jdbc.update(sql,
                    a.ticker(), a.name(), a.assetType().name(), a.sector(),
                    a.financialSector() ? 1 : 0, a.cyclical() ? 1 : 0, a.understandsBusiness() ? 1 : 0,
                    a.referencePrice(), a.bookValuePerShare(), a.eps(), a.avgDividendPerShare(), a.dividendYield12m(),
                    a.roe(), a.roe5yAvg(), a.netDebtToEbitda(), a.currentRatio(), a.payoutRatio(),
                    a.payoutAbove100TwoYears() ? 1 : 0, a.lossInTwoOfLastThreeYears() ? 1 : 0,
                    a.negativeOcfWithPositiveProfit() ? 1 : 0, a.recurringDilution() ? 1 : 0,
                    a.piotroskiScore(), a.altmanZDoublePrime(), a.dailyLiquidity(),
                    a.vacancyRate(), a.largestTenantShare(), a.targetWeight(),
                    a.catalysts(), a.risks(), a.dataSource(), a.updatedAt(),
                    String.join(",", a.missingFields()), a.moeda()
            );
        }
    }

    private static java.util.Set<String> parseMissing(String raw) {
        if (raw == null || raw.isBlank()) {
            return java.util.Set.of();
        }
        return java.util.Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }

    public Map<String, AssetFundamentals> findAllAsMap() {
        List<AssetFundamentals> list = jdbc.query(
                "SELECT * FROM asset_fundamentals ORDER BY ticker ASC",
                (rs, i) -> new AssetFundamentals(
                        rs.getString("ticker"),
                        rs.getString("name"),
                        AssetType.valueOf(rs.getString("asset_type")),
                        rs.getString("sector"),
                        rs.getInt("financial_sector") == 1,
                        rs.getInt("cyclical") == 1,
                        rs.getInt("understands_business") == 1,
                        rs.getDouble("reference_price"),
                        rs.getDouble("book_value_per_share"),
                        rs.getDouble("eps"),
                        rs.getDouble("avg_dividend_per_share"),
                        rs.getDouble("dividend_yield_12m"),
                        rs.getDouble("roe"),
                        rs.getDouble("roe_5y_avg"),
                        rs.getDouble("net_debt_to_ebitda"),
                        rs.getDouble("current_ratio"),
                        rs.getDouble("payout_ratio"),
                        rs.getInt("payout_above_100_two_years") == 1,
                        rs.getInt("loss_in_two_of_last_three_years") == 1,
                        rs.getInt("negative_ocf_with_positive_profit") == 1,
                        rs.getInt("recurring_dilution") == 1,
                        rs.getInt("piotroski_score"),
                        rs.getDouble("altman_z_double_prime"),
                        rs.getDouble("daily_liquidity"),
                        rs.getDouble("vacancy_rate"),
                        rs.getDouble("largest_tenant_share"),
                        rs.getDouble("target_weight"),
                        rs.getString("catalysts"),
                        rs.getString("risks"),
                        rs.getString("data_source"),
                        rs.getString("updated_at"),
                        parseMissing(rs.getString("missing_fields")),
                        rs.getString("moeda")
                )
        );
        return list.stream().collect(Collectors.toMap(AssetFundamentals::ticker, Function.identity()));
    }
}
