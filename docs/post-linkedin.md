# Rascunho de Post — LinkedIn (Foco Técnico em Engenharia & Dados)

> *Rascunho pronto para revisão manual. Não foi publicado automaticamente.*

---

**Texto sugerido:**

Resolvi tirar do papel um problema real que eu tinha na minha rotina: consolidar meus investimentos da B3 sem depender de planilha solta nem de integrações fechadas.

Logo no começo bati na primeira restrição prática: pessoa física não tem acesso direto ao Open Finance oficial do Banco Central. Em vez de travar o projeto, desenhei uma arquitetura simples e viável em **Java 17 + Spring Boot 3 + SQLite** — o **Candivest**.

O que mais deu trabalho (e mais ensinou) não foi a tela, foi a engenharia de dados por trás:

1. **Importação de extrato da B3 (OpenCSV):** arquivos reais vêm com separador `;`, moeda `R$`, vírgula decimal e acentuação. Tratei normalização e idempotência direto no banco (`INSERT OR IGNORE` com chave composta) para o mesmo CSV nunca duplicar lançamento.
2. **Preço médio com regra fiscal real:** compra e subscrição somam taxas no custo; venda reduz quantidade sem mexer no preço médio; desdobramento preserva o custo total. Tudo coberto com testes unitários em JUnit.
3. **Resiliência em API externa:** consumo de cotações via `HttpClient` nativo + Jackson na `brapi.dev`, com cache local no SQLite (TTL de 15 min) e fallback para snapshot caso a API oscile ou atinja limite gratuito.
4. **Regras desacopladas com Strategy Pattern:** cada filtro da minha tese (segurança/alavancagem, valuation com juro real, qualidade operacional e dividendos) virou uma classe isolada, lendo parâmetros de um arquivo `tese.yml` — sem números chumbados no código.

No fim, além de resolver uma dor real, o projeto virou um laboratório completo de **integridade de dados, SQL, APIs REST e código limpo**.

O código e a documentação da arquitetura estão abertos no GitHub: https://github.com/joaocandidoo/CandInvest

Se você também trabalha com Java ou sistemas de dados, como costuma estruturar regras de negócio que mudam com frequência — prefere tabela no banco ou arquivo de configuração versionado?

#Java #SpringBoot #SQL #EngenhariaDeSoftware #Backend #ProjetosDePortfolio #TI
