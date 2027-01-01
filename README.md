# CandInvest — Consolidador B3, Motor de Tese Quantitativa e Copiloto IA

O **CandInvest** é uma plataforma web em **Java 21 + Spring Boot 3** para consolidação de carteiras de Ações e FIIs da B3, avaliação fundamentalista automatizada voltada à renda passiva de longo prazo e suporte analítico com **Google Gemini API** — mantendo **100% da matemática financeira e fiscal determinística no backend Java**.

---

## Principais Funcionalidades

- **Consolidação Fiscal B3 (`PositionCalculator` & `B3CsvImporter`)**:
  - Importação idempotente de extratos CSV da B3 com tratamento de moeda (`R$`), separador `;` e vírgula decimal.
  - Cálculo exato em `BigDecimal` do preço médio fiscal conforme regras da Receita Federal (compras e subscrições incorporam taxas ao custo de aquisição; vendas reduzem quantidade sem alterar o PM; desdobramentos preservam o custo total).
- **Motor de Tese Quantitativa (`ThesisEngine` — Strategy Pattern)**:
  - **Regra Dual de Bazin**: preço-teto pelo piso clássico de `6% a.a.` combinado ao juro real da **NTN-B longa** (parametrizado em `tese.yml`, sem uso de Selic nominal pura).
  - **Valuation & Qualidade**: Número de Graham, ROE, Payout sustentável, Piotroski F-Score e Altman Z''.
  - **Inversão de Munger (Bloqueios de Segurança)**: trava automática para alavancagem excessiva (`Dívida Líquida/EBITDA > 3,5x`), com exceção explícita para bancos e seguradoras.
  - **Critérios para FIIs (Tijolo e Papel)**: teto de `P/VP`, spread mínimo sobre a NTN-B, liquidez diária, vacância máxima e concentração por inquilino/devedor.
- **Alocador Inteligente de Aportes (`SmartContributionAllocator`)**:
  - Cálculo de concentração da carteira via índice **HHI** e número efetivo de ativos, distribuindo novos aportes apenas entre ativos elegíveis (`COMPRAR`) segundo pesos-alvo e margem de segurança.
- **Radar "Oportunidades Agora" (`OpportunityScannerService`)**:
  - Varredura em tempo real de ativos da B3 via `brapi.dev` e `Yahoo Finance` (com cache local em SQLite e histórico de 12 meses de cotações e dividendos).
- **Copiloto Analítico & Leitura de PDFs (`GeminiApiClient`)**:
  - **Parecer Executivo & Chat com Function Calling** (`POST /api/portfolio/ai-explain` e `POST /api/portfolio/ai-chat`) acoplados aos serviços Java para simulações de cenários (*"E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?"*).
  - **Extração Estruturada de PDFs** (`POST /api/fundamentals/extract-pdf`) com *JSON Schema* estrito e etapa obrigatória de revisão/confirmação humana (`POST /api/fundamentals/confirm`).
  - **Auditoria de Red Flags Qualitativas** via **Decisions API** (risco de crédito/inquilinos, risco regulatório/provisões e diluição/dividendos não recorrentes).
  - **Fallback Determinístico Local**: caso `GEMINI_API_KEY` não esteja configurada ou ocorra falha de rede, todos os fluxos continuam operando localmente sem interrupção.
- **Privacidade por Padrão (`PrivacySanitizer`)**:
  - Sanitização automática de CPFs, CNPJs, e-mails e dados bancários; apenas tickers públicos, múltiplos e pesos percentuais anonimizados são enviados à camada de IA.

---

## Arquitetura do Sistema

```mermaid
flowchart LR
    CSV["Extrato B3 (.csv)"] --> IMP["B3CsvImporter (OpenCSV)"]
    IMP --> DB[("SQLite Local")]
    MKT["Yahoo Finance + brapi.dev"] --> CLIENT["B3MarketDataClient"]
    CLIENT --> DB
    TESE["tese.yml"] --> ENGINE["ThesisEngine (Strategy Pattern)"]
    DB --> APP["PortfolioService + OpportunityScannerService"]
    APP --> ENGINE
    APP --> ALLOC["SmartContributionAllocator"]
    APP --> SAN["PrivacySanitizer"]
    SAN --> AI["AiCopilotService + PdfFundamentalsService"]
    AI --> GEM["GeminiApiClient"]
    GEM --> DB
    APP --> REST["Controllers REST"]
    AI --> REST
    REST --> UI["Frontend Web (index.html + styles.css + app.js)"]
```

---

## Tecnologias Utilizadas

| Camada | Tecnologias |
| :--- | :--- |
| **Linguagem & Runtime** | Java 21 |
| **Backend & API REST** | Spring Boot 3.4.3 (`spring-boot-starter-web`, `spring-boot-starter-jdbc`) |
| **Banco de Dados & Cache** | SQLite 3 (`org.xerial:sqlite-jdbc:3.49.1.0`) |
| **Ingestão & HTTP** | OpenCSV 5.9, Jackson, Java `HttpClient` nativo |
| **Inteligência Artificial** | Google Gemini API (`Interactions API` + `Decisions API`) com cache SHA-256 |
| **Dados de Mercado** | Yahoo Finance Chart API & `brapi.dev` |
| **Frontend** | HTML5, CSS3 e JavaScript Vanilla modular (sem frameworks pesados) |
| **Build & Testes** | Gradle 8, JUnit 5, Spring Boot Test, AssertJ |

---

## Estrutura de Pastas

```text
CandInvest/
├── docs/                                  # Relatorios tecnicos e estudos de mercado
│   ├── post-linkedin.md
│   └── relatorio-bigdata.md
├── src/
│   ├── main/
│   │   ├── java/com/candivest/
│   │   │   ├── CandivestApplication.java  # Ponto de entrada Spring Boot
│   │   │   ├── application/               # Casos de uso, Copiloto IA, Scanner e PrivacySanitizer
│   │   │   ├── domain/                    # Modelos imutaveis (records), regras (Strategy) e calculadoras
│   │   │   ├── infrastructure/            # SQLite repositories, OpenCSV, clientes B3 e Gemini API
│   │   │   └── interfaces/rest/           # Controllers REST (/api/portfolio, /api/fundamentals, etc.)
│   │   └── resources/
│   │       ├── application.yml            # Configuracoes Spring, SQLite e integracoes
│   │       ├── schema.sql                 # DDL automatico das tabelas SQLite
│   │       ├── tese.yml                   # Parametros versionados da tese quantitativa
│   │       ├── data/                      # Dados sinteticos de exemplo para bootstrap inicial
│   │       └── static/                    # Interface web (index.html, styles.css, app.js)
│   └── test/java/com/candivest/           # Testes unitarios e de integracao (100% offline)
├── gradle/wrapper/                        # Gradle Wrapper 8.11.1 (sem necessidade de instalar Gradle)
├── scripts/
│   ├── Abrir CandInvest.cmd               # Atalho Windows (1 clique)
│   ├── abrir-candinvest.ps1               # Script launcher em background + abertura do navegador
│   └── run-candinvest.ps1                 # Script para iniciar via Gradle Wrapper (gradlew.bat)
├── .env.example                           # Modelo de variaveis de ambiente opcionais
├── .gitignore                             # Protecao contra upload de bancos locais, .env e caches
├── LICENSE                                # Todos os direitos reservados (uso exclusivo para visualização e portfólio — veja o arquivo LICENSE)
├── build.gradle                           # Dependencias e configuracao de build Java 21
├── gradlew                                # Gradle Wrapper (Linux / macOS)
├── gradlew.bat                            # Gradle Wrapper (Windows)
└── settings.gradle                        # Definicao do projeto Gradle
```

---

## Como Instalar e Rodar

### 1. Pré-requisitos
- **Java JDK 21** ou superior instalado (`java -version`)
- Não é necessário instalar o Gradle manualmente (o repositório inclui o **Gradle Wrapper 8.11.1**).

### 2. Clonar o repositório
```bash
git clone https://github.com/joaocandidoo/CandInvest.git
cd CandInvest
```

### 3. Configurar variáveis de ambiente (Opcional)
Consulte o arquivo `.env.example`. Nenhuma chave é obrigatória para executar o sistema (o fallback determinístico local funciona offline), mas você pode habilitar a camada Google Gemini e ampliar o limite da `brapi.dev`:

**PowerShell (Windows):**
```powershell
$env:GEMINI_API_KEY = "SUA_CHAVE_DO_GOOGLE_AI_STUDIO"
$env:CANDIVEST_AI_MODEL = "gemini-helium"   # Opcional (ou gemini-3.5-flash-lite)
$env:BRAPI_TOKEN = "SEU_TOKEN_BRAPI"        # Opcional
```

**Bash (Linux / macOS):**
```bash
export GEMINI_API_KEY="SUA_CHAVE_DO_GOOGLE_AI_STUDIO"
export CANDIVEST_AI_MODEL="gemini-helium"
export BRAPI_TOKEN="SEU_TOKEN_BRAPI"
```

### 4. Executar a aplicação

**Opção A — Via Gradle Wrapper (Windows):**
```powershell
.\gradlew.bat bootRun
```

**Via Gradle Wrapper (Linux / macOS):**
```bash
./gradlew bootRun
```

**Opção B — Via scripts em `scripts/` no Windows:**
```powershell
.\scripts\run-candinvest.ps1
```
Ou dê duplo clique em `scripts\Abrir CandInvest.cmd` (launcher em background + abertura automática do navegador).

**Opção C — Gerando e executando o JAR empacotado:**
```powershell
.\gradlew.bat bootJar
java -jar build/libs/candivest-1.0.0.jar
```

Após iniciar, abra no navegador: **`http://localhost:8080`**

> Na primeira execução, o banco local `candivest.db` (ignorado pelo Git) é criado automaticamente a partir de `schema.sql` com dados simulados de demonstração, permitindo importar seu próprio extrato CSV da B3 pela interface.

### 5. Executar os testes automatizados
```powershell
.\gradlew.bat test --no-daemon
```

---

## Principais Endpoints da API REST

- `GET /api/portfolio?aporte=1000` — Carteira consolidada, métricas HHI, vereditos da tese e sugestão de rateio.
- `GET /api/opportunities/now` — Ativos do radar aprovados como `COMPRAR` na cotação em tempo real.
- `GET /api/assets/{ticker}` — Detalhamento fundamentalista, regras avaliadas e histórico de 12 meses.
- `POST /api/portfolio/import-csv` — Upload idempotente de extrato de negociação/proventos da B3 (`.csv`).
- `POST /api/portfolio/ai-explain` — Parecer executivo da carteira anonimizada.
- `POST /api/portfolio/ai-chat` — Chat interativo com *Function Calling* no motor Java.
- `POST /api/fundamentals/extract-pdf` & `POST /api/fundamentals/confirm` — Extração estruturada e auditoria de PDFs com confirmação humana.

---

## Documentação Complementar

- [Relatório de Mercado & Aplicação da Tese](docs/relatorio-bigdata.md)
- [Rascunho Técnico sobre Arquitetura e Engenharia de Dados](docs/post-linkedin.md)

> **Aviso Legal:** O CandInvest é um projeto de engenharia de software e estudo quantitativo baseado em critérios objetivos configuráveis pelo usuário. Nenhuma informação exibida constitui recomendação individual de investimento.
