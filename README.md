# doc-qa-assistant

[Português](#português) | [English](#english)

---

## Português

Serviço **Spring Boot 3.5 (Java 21)** de **perguntas e respostas sobre documentos (RAG grounded)**: ingere textos (JSON ou upload multipart `.txt`/`.md`), divide em trechos com sobreposição (*chunking*), indexa em banco relacional (Flyway + H2/PostgreSQL), realiza **busca por similaridade TF-IDF + Cosseno**, gera respostas **citando explicitamente as fontes (`[1]`, `[2]`)** e **recusa responder quando não há evidência suficiente** acima do limiar mínimo. Suporta **Ollama local opcional e configurável** (`app.llm.provider=ollama`), mantendo testes 100% determinísticos e sem rede.

### Arquitetura

```
Ingestão (POST /api/documents ou /api/documents/upload)
   │  └─ SHA-256 deduplication + TextChunker (max 420 chars, overlap 80)
   ▼
Banco Relacional (documents + document_chunks via Flyway)
   │
   ▼
Pergunta (POST /api/qa/ask)
   ├─ TfIdfSimilarityEngine (tokenização Unicode + stopwords PT/EN + cosseno L2)
   ├─ Retrieval Gate (minScore = 0.14): se vazio → RECUSA sem chamar LLM
   └─ AnswerGenerator
        ├─ extractive (padrão, determinístico, zero rede)
        └─ ollama (opcional: POST /api/chat local, p.ex. llama3.1:8b)
```

### Avaliação de qualidade da busca (conjunto sintético)

A suíte `SyntheticRetrievalEvaluationTest` avalia automaticamente um corpus sintético fictício de **6 documentos** (*Northwind Cloud Corp*: políticas de backup, incidentes, reembolso, janela de manutenção, MFA e férias) contra **10 perguntas rotuladas** (**7 respondíveis** + **3 fora de escopo**):

| Métrica | Valor medido |
|---|---|
| `Recall@1` (documento esperado em 1º lugar) | `1.000` (7/7) |
| `Recall@3` (documento esperado no top-3) | `1.000` (7/7) |
| `MRR` (Mean Reciprocal Rank) | `1.000` |
| `Refusal Accuracy` (recusa correta em perguntas sem base) | `1.000` (3/3) |
| `False Refusal Rate` (recusa indevida em perguntas com base) | `0.000` (0/7) |

### Como rodar os testes sem rede (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
```

### Como subir e testar ponta a ponta (PowerShell 5.1)

1. Empacote e suba no modo padrão (`extractive` + H2 em memória, porta `8085`):
```powershell
.\mvnw.cmd -B package -DskipTests
java -jar target\doc-qa-assistant-1.0.0.jar
```

2. Em outro terminal PowerShell 5.1, ingira um documento e faça perguntas com e sem base:
```powershell
$doc = @{
  title = "Backup Policy"
  sourceName = "backup-policy.md"
  content = "Production PostgreSQL databases run automated full snapshots every night at 02:00 UTC. Snapshots are retained for 30 days. RPO is 15 minutes and RTO is 2 hours."
} | ConvertTo-Json

Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/documents `
  -ContentType "application/json" -Body $doc

# Pergunta com base → responde com citação [1]
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "How long are database snapshots retained?" } | ConvertTo-Json)

# Pergunta sem base → answered = false, citations = []
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "What is the capital of Mars?" } | ConvertTo-Json)
```

3. **Modo Ollama local (opcional):** se você já tiver o Ollama rodando localmente com um modelo instalado (por exemplo `llama3.1:8b`), basta definir as variáveis antes de subir o jar:
```powershell
$env:LLM_PROVIDER = "ollama"
$env:OLLAMA_BASE_URL = "http://127.0.0.1:11434"
$env:OLLAMA_MODEL = "llama3.1:8b"
java -jar target\doc-qa-assistant-1.0.0.jar
```

### Limitações declaradas

- **Busca lexical (TF-IDF + cosseno), sem embeddings densos:** funciona muito bem quando há sobreposição de vocabulário (incluindo acentos normalizados), mas não captura paráfrases puramente semânticas sem termos em comum (ex.: "férias" vs "recesso remunerado").
- **Escala da busca em memória:** `DocumentQaService` carrega os chunks do banco para ranqueamento TF-IDF em memória; adequado para centenas/alguns milhares de trechos, não para corpora massivos (que exigiriam índice invertido ou `pgvector`).
- **Conjunto de avaliação pequeno e sintético:** `1.000` em 10 consultas fictícias demonstra o funcionamento do pipeline e do limiar de recusa, mas não substitui avaliação em documentos reais com ambiguidade e ruído.
- **Formato de documentos:** ingere texto puro e Markdown UTF-8 (`.txt`, `.md`); PDF/DOCX não são parseados.
- **Geração via Ollama:** depende de o Ollama estar ativo localmente; mesmo com prompt restritivo, modelos generativos ainda podem parafrasear de forma imprecisa, razão pela qual as citações literais (`excerpt`) acompanham toda resposta.

---

## English

**Spring Boot 3.5 (Java 21)** grounded **Document Q&A (RAG)** service: ingests documents (JSON or multipart `.txt`/`.md` upload), splits text into overlapping chunks, indexes chunks in a relational database (Flyway + H2/PostgreSQL), performs **TF-IDF + Cosine Similarity retrieval**, answers with **explicit source citations (`[1]`, `[2]`)**, and **refuses when no retrieved evidence meets the similarity threshold**. Supports an **optional, configurable local Ollama backend** while keeping tests 100% deterministic and offline.

### Synthetic retrieval benchmark (`SyntheticRetrievalEvaluationTest`)

Evaluated on 6 fictional handbook documents and 10 labeled queries (7 answerable + 3 out-of-scope):
- `Recall@1`: `1.000` (7/7)
- `Recall@3`: `1.000` (7/7)
- `MRR`: `1.000`
- `Refusal Accuracy`: `1.000` (3/3)
- `False Refusal Rate`: `0.000` (0/7)

### Running tests (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
```

### Declared limitations

- **Lexical TF-IDF retrieval (no dense embeddings):** misses pure synonym/semantic matches with zero shared terms.
- **In-memory scoring over loaded chunks:** suitable for small/medium document collections; large corpora require an inverted index or vector DB.
- **Small synthetic evaluation set:** validates pipeline behavior and refusal gating, not real-world domain recall.
- **Plain text / Markdown UTF-8 only:** binary formats (PDF/DOCX) are out of scope.

## License

MIT — Copyright (c) 2026 EaRHickenbick. See [LICENSE](LICENSE).
