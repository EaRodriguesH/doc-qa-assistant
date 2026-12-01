# doc-qa-assistant

[Português](#português) | [English](#english)

---

## Português

Serviço **Spring Boot 3.5 (Java 21)** de **perguntas e respostas sobre documentos (RAG grounded)** com persistência em **PostgreSQL + Flyway**, **Docker Compose**, **ciclo de vida completo de documentos** (criar, deduplicar por SHA-256, listar com paginação/filtro, detalhar chunks, atualizar com versionamento e proteção contra conflito, reindexar, remover), **ingestão assíncrona com máquina de estados (`PENDING → PROCESSING → READY | FAILED`)**, **busca híbrida melhorada comparada ao baseline TF-IDF**, **histórico persistido de perguntas e citações**, **recusa automática quando sem base** e **integração opcional com Ollama local** (com tratamento de erro `503` ou fallback configurável).

### Arquitetura

```
Ingestão Síncrona (POST /api/documents, /api/documents/upload)
Ingestão Assíncrona (POST /api/documents/async → 202 Accepted)
   │  ├─ Deduplicação SHA-256 + TextChunker (max 420 chars, overlap 80)
   │  └─ Worker @Async ("ingestionExecutor"): PENDING → PROCESSING → READY | FAILED
   ▼
PostgreSQL 16 + Flyway (V1__init_doc_qa.sql, V2__lifecycle_async_and_qa_history.sql)
   ├─ documents (status, version, raw_content, content_hash, indexed_at)
   ├─ document_chunks (chunk_index, start_offset, end_offset, content)
   └─ qa_history + qa_history_citations (auditoria de perguntas, respostas, recusas e fontes)
   ▼
Pergunta (POST /api/qa/ask)
   ├─ Somente documentos READY entram na busca
   ├─ ChunkRetriever:
   │    ├─ hybrid (padrão): BM25 (k1=1.5, b=0.75) + LightStemmer PT/EN + title boost + char 4-gram cosine + cobertura IDF
   │    └─ tfidf (baseline): TF-IDF + cosseno L2
   ├─ Retrieval Gate (minScore): se nenhum trecho passa → RECUSA sem chamar LLM
   └─ AnswerGenerator:
        ├─ extractive (padrão, determinístico, zero rede)
        └─ ollama (opcional: POST /api/chat local; HTTP 503 ou fallback extrativo opt-in)
```

### Principais endpoints

- **Documentos:** `POST /api/documents`, `POST /api/documents/async` (`202`), `POST /api/documents/upload` (`?async=true|false`), `GET /api/documents?status=READY&page=0&size=20`, `GET /api/documents/{id}`, `PUT /api/documents/{id}`, `POST /api/documents/{id}/reindex`, `POST /api/documents/reindex-all`, `DELETE /api/documents/{id}`
- **Busca e Q&A:** `POST /api/search`, `POST /api/qa/ask`, `GET /api/qa/history?answered=true|false`, `GET /api/qa/history/{id}`

### Avaliação de busca: calibração vs conjunto cego difícil (held-out)

Para evitar métricas triviais (`1.000` em tudo), a suíte `SyntheticRetrievalEvaluationTest` separa:
1. **Conjunto de calibração** (3 docs, 4 consultas): usado para calibrar os limiares (`minScoreTfIdf = 0.14`, `minScoreHybrid = 0.17`).
2. **Conjunto cego (held-out)** (**10 documentos fictícios em 5 pares confusores**: backup de produção vs laptop, viagem vs home office, acesso produtivo vs visitante, SEV-1 vs manutenção programada, férias vs licença médica/parental; **20 perguntas**: **14 respondíveis com paráfrases** + **6 perguntas fora de escopo plausíveis** que compartilham vocabulário corporativo como *reimbursement*, *policy*, *contractors*).

Resultados reais medidos no conjunto held-out:

| Estratégia | `Recall@1` | `Recall@3` | `MRR` | `Refusal Accuracy` (6 OOS) | `False Refusal Rate` (14 respondíveis) |
|---|---|---|---|---|---|
| `tfidf` (baseline) | `0.857` (12/14) | `0.929` (13/14) | `0.893` | `0.167` (1/6) | `0.071` (1/14) |
| `hybrid` (padrão) | `0.857` (12/14) | `0.857` (12/14) | `0.857` | `0.833` (5/6) | `0.143` (2/14) |

**Leitura honesta do tradeoff:**
- O baseline `tfidf` recupera mais documentos no top-3 (`0.929`), mas aceita 5 de 6 perguntas fora de escopo plausíveis (`Refusal Accuracy = 0.167`) porque coincidências isoladas de palavras corporativas já superam o limiar.
- A busca `hybrid` eleva `Refusal Accuracy` de `0.167` para `0.833` (5/6 recusas corretas), mantendo `Recall@1 = 0.857`, ao custo de 1 falsa recusa adicional em paráfrase com pouca sobreposição lexical (`False Refusal Rate = 0.143`).

### Como rodar os testes sem Docker e sem rede (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
```

### Como subir com PostgreSQL via Docker Compose (PowerShell 5.1)

1. Copie `.env.example` para `.env` (opcional — há defaults locais de desenvolvimento):
```powershell
Copy-Item .env.example .env
```

2. Suba PostgreSQL 16 (`:5436`) e a aplicação (`:8085`):
```powershell
docker compose up -d --build
```

3. Valide a saúde e exercite o fluxo completo:
```powershell
Invoke-RestMethod -Uri http://localhost:8085/actuator/health

$doc = @{
  title = "Backup Policy"
  sourceName = "backup-policy.md"
  content = "Production PostgreSQL databases run automated full snapshots every night at 02:00 UTC. Snapshots are retained for 30 days. RPO is 15 minutes and RTO is 2 hours."
} | ConvertTo-Json

Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/documents `
  -ContentType "application/json" -Body $doc

# Pergunta respondível (cita fonte [1] e grava histórico)
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "How long are database snapshots retained?" } | ConvertTo-Json)

# Pergunta fora de escopo plausível (recusada)
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "What is the monthly commuter transit pass reimbursement?" } | ConvertTo-Json)

# Consultar histórico persistido com citações
Invoke-RestMethod -Uri "http://localhost:8085/api/qa/history?page=0&size=10"
```

4. Derrube apenas este projeto:
```powershell
docker compose down -v
```

### Modo Ollama local (opcional, PowerShell 5.1)

Com o Ollama rodando localmente em `127.0.0.1:11434` e um modelo já presente (ex.: `llama3.1:8b`):

```powershell
$env:LLM_PROVIDER = "ollama"
$env:OLLAMA_BASE_URL = "http://127.0.0.1:11434"
$env:OLLAMA_MODEL = "llama3.1:8b"
$env:OLLAMA_FALLBACK_TO_EXTRACTIVE = "false"
.\mvnw.cmd -B package -DskipTests
java -jar target\doc-qa-assistant-1.0.0.jar
```

Quando o Ollama está indisponível ou retorna erro, o serviço responde `503 Service Unavailable` (`ProblemDetail`); se `OLLAMA_FALLBACK_TO_EXTRACTIVE=true`, cai graciosamente para `extractive-fallback` com `fallbackUsed=true`.

### Limitações declaradas

- **Sem embeddings densos:** mesmo com BM25, stemming leve e 4-gramas de caracteres, paráfrases sem vocabulário em comum ainda sofrem falsas recusas (`False Refusal Rate = 0.143` no conjunto held-out); para semântica profunda é necessário um modelo de embeddings + índice vetorial (`pgvector`).
- **Ranqueamento em memória sobre chunks `READY`:** adequado para bases pequenas e médias; corpora grandes exigiriam busca full-text no banco (`tsvector`) ou motor dedicado.
- **Formato de entrada:** apenas texto UTF-8 / Markdown; PDF/DOCX não são parseados.
- **Processamento assíncrono em memória (`ThreadPoolTaskExecutor`):** se a JVM cair durante `PROCESSING`, o documento precisa ser reindexado via `POST /api/documents/{id}/reindex` (não há fila distribuída externa).
- **Sem autenticação/autorização:** foco no pipeline de ingestão, recuperação, recusa e auditoria.

---

## English

**Spring Boot 3.5 (Java 21)** grounded **Document Q&A (RAG)** service with **PostgreSQL + Flyway**, **Docker Compose**, full **document lifecycle** (create, SHA-256 deduplication, paginated listing/filtering, chunk inspection, versioned update with conflict protection, reindex, delete), **asynchronous ingestion with state tracking (`PENDING → PROCESSING → READY | FAILED`)**, **hybrid BM25 + char n-gram retrieval compared against a TF-IDF baseline**, **persisted Q&A history with citations**, **ungrounded refusal gating**, and **optional local Ollama integration** (`503` handling or opt-in extractive fallback).

### Held-out synthetic retrieval benchmark (`SyntheticRetrievalEvaluationTest`)

Evaluated on 10 fictional documents in 5 confusable pairs and 20 held-out queries (14 answerable with paraphrases + 6 plausible out-of-scope corporate questions), separate from the calibration set:

| Strategy | `Recall@1` | `Recall@3` | `MRR` | `Refusal Accuracy` | `False Refusal Rate` |
|---|---|---|---|---|---|
| `tfidf` (baseline) | `0.857` | `0.929` | `0.893` | `0.167` | `0.071` |
| `hybrid` (default) | `0.857` | `0.857` | `0.857` | `0.833` | `0.143` |

### Running tests & Docker Compose (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
docker compose up -d --build
docker compose down -v
```

### Declared limitations

- **No dense vector embeddings:** pure paraphrases with zero shared stems can still trigger false refusals (`0.143` on held-out).
- **In-memory scoring over `READY` chunks:** suited for small/medium corpora; large corpora need `pgvector` or DB full-text search.
- **Plain text / Markdown UTF-8 only; in-process `@Async` executor; no auth layer.**

## License

MIT — Copyright (c) 2026 EaRHickenbick. See [LICENSE](LICENSE).
