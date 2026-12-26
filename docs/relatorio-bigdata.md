# Relatório de Mercado & Aplicação da Tese — Candivest

**Data de referência:** 22/12/2026  
**Fonte de inteligência financeira:** [Bigdata.com](https://bigdata.com) (FMP, Quartr, FXStreet, InfoMoney, Emergen Research, Fiis.com.br, Case de Valor, BrFiis, BB BI e Tesouro Transparente/ANBIMA).

> *Aviso: este relatório aplica critérios quantitativos da tese pessoal (`candivest-tese`) para estudo técnico e disciplina de aportes. Não é recomendação individual de investimento.*

---

## 1. Cenário Macro Brasil (Base da Regra Dual)

Na tese do Candivest, **nunca usamos a Selic nominal pura no preço-teto de Bazin**. Trabalhamos com o piso clássico de **6% a.a.** combinado ao **juro real da NTN-B longa**:

- **Selic nominal:** `13,75% a.a.` ([FXStreet — Dec 09, 2026](https://www.fxstreet.com))
- **IPCA (12m / recente):** `4,82% a.a.` (IPCA nov/2026 +0,36% MoM — [FXStreet — Dec 11, 2026](https://www.fxstreet.com) / [Valor Investido](https://valorinvestido.com.br/ativo/KNCR11))
- **NTN-B longa (Tesouro IPCA+ 2035):** **`IPCA + 7,39% a.a.`** ([BRradar / Tesouro Transparente — Dec 18, 2026](https://brradar.com.br/indicador/tesouro-direto-ipca-2035), [Valr / ANBIMA — Dec 21, 2026](https://www.valr.com.br/fixed-income/tesouro/NTN_B/2035-05-15/))
- **Ibovespa (`^BVSP`):** `167.388,40 pts` ([FMP — Dec 22, 2026](https://site.financialmodelingprep.com))

---

## 2. Tabela Decisória — Carteira-Modelo B3

*Preços médios abaixo vêm do extrato de exemplo (`extrato-b3-exemplo.csv`, dado simulado de lançamentos). Cotações, múltiplos, riscos e catalisadores são dados reais coletados via [Bigdata.com](https://bigdata.com).*

| Ativo | Classe | PM (Simulado) | Preço Atual | Bazin 6% | Ref. NTN-B (7,39%) | Teto Aplicável | Margem / Spread | Bloqueios | Nota | Veredito |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **MXRF11** | FII Papel | R$ 9,10 | R$ 8,55 | R$ 19,83 | R$ 12,67 | **R$ 9,48** *(P/VP 1,02)* | P/VP 0,92 · **+6,47 p.p.** | Nenhum | **93/100** | **COMPRAR** |
| **KNCR11** | FII Papel | R$ 101,50 | R$ 102,30 | R$ 226,33 | R$ 144,62 | **R$ 104,23** *(P/VP 1,02)* | P/VP 1,00 · **+5,88 p.p.** | Nenhum | **90/100** | **COMPRAR** |
| **HGLG11** | FII Tijolo | R$ 151,00 | R$ 147,00 | R$ 225,83 | R$ 144,30 | **R$ 144,30** *(NTN-B+2pp)* | P/VP 0,87 · **+1,94 p.p.** | Nenhum | **79/100** | **AGUARDAR** |
| **BBAS3** | Ação (Banco) | R$ 20,15 | R$ 14,93 | R$ 24,17 | R$ 19,62 | **R$ 19,62** *(Graham R$ 37,80)* | **+23,9%** *(ROE 5,9%)* | Nenhum *(Exceção Banco)* | **66/100** | **AGUARDAR** |
| **WEGE3** | Ação | R$ 44,60 | R$ 47,64 | R$ 12,50 | R$ 10,15 | **R$ 10,15** *(Graham R$ 13,06)* | **-369,4%** | Nenhum | **55/100** | **CARO** |
| **TAEE11** | Ação (Unit) | R$ 37,87 | R$ 39,02 | R$ 50,00 | R$ 40,60 | **R$ 40,60** *(Graham R$ 50,65)* | +3,9% *(Bloq. Dívida)* | **Dív/EBITDA 4,75x > 3,5x** | **45/100** | **EVITAR** |

---

## 3. Leitura por Ativo (Riscos, Catalisadores e Regra Aplicada)

### MXRF11 — **COMPRAR**
- **Por que entra:** Cota a R$ 8,55 com P/VP de `0,92x` (desconto de 8% sobre o VP de R$ 9,29), DY 12m de `13,86%` (spread de `+6,47 p.p.` acima da NTN-B), liquidez de R$ 18,3 mi/dia e 98 CRIs na carteira ([Case de Valor](https://casedevalor.com.br/fiis/MXRF11)).
- **Risco para monitorar:** Perfil híbrido/middle-risk (67,8% CRI, 12,7% FIIs, SPEs) pede atenção a crédito e indexadores.

### KNCR11 — **COMPRAR**
- **Por que entra:** Carteira *high grade* pós-fixada em CDI (161 operações, maior posição de apenas 4,8% do crédito), liquidez acima de R$ 22 mi/dia, DY 12m de `13,27%` (spread `+5,88 p.p.`) e P/VP justo em `1,00x`, dentro do teto de `1,02x` para FII de papel ([BrFiis](https://brfiis.com.br/fundos/KNCR11/ativos), [InvesTalk BB BI](https://investalk.bb.com.br/fiis/KNCR11)).
- **Risco para monitorar:** Não tem desconto patrimonial extra hoje e tende a reduzir o rendimento nominal quando a Selic cair.

### HGLG11 — **AGUARDAR**
- **Por que esperar:** É um dos fundos logísticos mais sólidos da B3 (36 imóveis, vacância baixa de `2,5%`, liquidez R$ 17,3 mi/dia e P/VP bem descontado em `0,87x`). Porém, com a NTN-B em `7,39%`, o DY de `9,33%` entrega spread de `+1,94 p.p.` — um fio abaixo do mínimo de `2,0 p.p.` da sua tese ([Fiis.com.br](https://fiis.com.br/hglg11/), [Stonx](https://cristianocosta.com.br/stonx/fiis/HGLG11)). Pequena queda na cota (abaixo de R$ 144,30) ou alívio na NTN-B já destrava compra.

### BBAS3 — **AGUARDAR**
- **Por que esperar:** Pela exceção de setor financeiro, o banco pula filtros de Dívida/EBITDA e Altman Z''. O desconto patrimonial chama atenção (`P/VP 0,47x`, preço R$ 14,93 abaixo do Bazin 6% e da ref. NTN-B). Porém, no Investor Day de dez/2026 o próprio banco destacou forte pressão de provisões na carteira rural/agronegócio (~R$ 81,5 bi estimados, lucro revisado para R$ 9–11 bi e ROE TTM caindo para `5,88%`) ([Quartr Transcripts — Dec 09, 2026](https://app.bigdata.com/documents/87A21EAE545E6337D12165A638BCAF94?cnum=19&cnum=78), [Emergen Research — Nov 23, 2026](https://app.bigdata.com/documents/D018B7706E2C5A354909B6130CA308F6?cnum=3956)).
- **Catalisador:** Balanço do 4T26 em **18/02/2027** e avanço na securitização/recuperação da carteira agro.

### WEGE3 — **CARO** *(para tese de renda passiva)*
- **Por que não aportar agora:** Empresa nota 10 em qualidade (caixa líquido `-0,18x` EBITDA, ROE `33,9%`, contrato de `3,4 GWh` no leilão de baterias BESS estimado em R$ 4,3 bi pelo Goldman Sachs e forte ciclo de T&D/data centers nos EUA — [InfoMoney — Dec 08, 2026](https://app.bigdata.com/documents/FD73E6492318BCF0DD2FF3E62C3BC3EC?cnum=2&cnum=1), [InfoMoney — Dec 02, 2026](https://app.bigdata.com/documents/C9D46BF98078ACACCD9C2EE0EF18292F?cnum=1&cnum=2)). Mas a R$ 47,64 (`P/L 31,8x`, `DY 0,84%`) está muito distante da margem de segurança de dividendos.
- **Catalisador:** Balanço do 4T26 em **24/02/2027**.

### TAEE11 — **EVITAR** *(bloqueio automático de alavancagem)*
- **Por que bloqueou:** Setor perene (BESST), ROE de `20,7%`, DY 12m de `8,01%` e rating `AAA(bra)`. Mesmo assim, a regra nº 1 da tese (Inversão de Munger) travou a compra porque a **Dívida Líquida/EBITDA está em `4,75x`**, acima do teto de bloqueio de `3,5x` ([FMP](https://site.financialmodelingprep.com)). Soma-se o risco regulatório da renovação das concessões de 2030–2032, cuja definição pela ANEEL ficou para o 1S27 ([Quartr Reports — Nov 12, 2026](https://app.bigdata.com/documents/3FDA159402652758CC10D412F00E97D0?cnum=85), [Quartr Transcripts — Nov 12, 2026](https://app.bigdata.com/documents/E396EC4659602C717929136380AA2F35?cnum=16&cnum=7&cnum=21)).
- **Catalisador:** Entrada operacional dos 5 ativos adquiridos em ago/2026 (reduzindo alavancagem), pagamento de R$ 1,06/unit em **27/01/2027** e balanço 4T26 em **17/03/2027**.

---

## Fontes de Dados (Data sources)
- [Bigdata.com](https://bigdata.com) — plataforma de pesquisa financeira utilizada nas consultas.
- [FMP (Financial Modeling Prep)](https://site.financialmodelingprep.com) — cotações, balanços, DRE, fluxo de caixa e múltiplos de `BBAS3`, `TAEE3/TAEE11`, `WEGE3` e `^BVSP`.
- [Quartr](https://quartr.com) — calendários de resultados, transcrições e slides (`BBAS3` Investor Day 09/12/2026; `TAEE11` 3T26 12/11/2026).
- [FXStreet](https://www.fxstreet.com) — Selic (13,75%), IPCA e indicadores macro Brasil.
- InfoMoney / Emergen Research / The Rio Times via Bigdata.com — cobertura de catalisadores e riscos de `WEGE3` e `BBAS3`.
- [BRradar / Tesouro Transparente](https://brradar.com.br/indicador/tesouro-direto-ipca-2035) e [Valr / ANBIMA](https://www.valr.com.br/fixed-income/tesouro/NTN_B/2035-05-15/) — taxa real da NTN-B 2035 (`7,39% + IPCA`).
- [OpçõesBR](https://opcoesbr.com.br/acoes/taee11), [InfoBolsa](https://infobolsa.com.br/stocks/taee11), [Fiis.com.br](https://fiis.com.br/hglg11/), [Case de Valor](https://casedevalor.com.br/fiis/MXRF11), [BrFiis](https://brfiis.com.br/fundos/KNCR11/ativos) e [InvesTalk BB BI](https://investalk.bb.com.br/fiis/KNCR11) — dados de mercado e informes CVM de `TAEE11`, `HGLG11`, `MXRF11` e `KNCR11`.
