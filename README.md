# doc-qa-assistant

[Português](#português) | [English](#english)

---

## Português

Serviço **Spring Boot 3.5 (Java 21)** de **perguntas e respostas sobre documentos (RAG grounded)** com persistência em **PostgreSQL + Flyway**, **Docker Compose**, **ciclo de vida completo de documentos** (criar, deduplicar, listar com paginação/filtro, detalhar chunks, atualizar com controle otimista `@Version` + `ETag`/`If-Match`, reindexar, remover), **ingestão assíncrona com estados (`PENDING → PROCESSING → READY | FAILED`)**, **validação estrita de upload UTF-8**, **busca híbrida BM25 comparada de forma justa ao baseline TF-IDF**, **histórico persistido de perguntas e citações**, **recusa automática quando sem base** e **integração opcional com Ollama local**.

### Principais recursos e garantias

- **Ciclo de vida e concorrência:** `POST /api/documents`, `POST /api/documents/async` (`202`), `POST /api/documents/upload` (`?async=true|false`), `GET /api/documents?status=READY&page=0&size=20`, `GET /api/documents/{id}` (retorna `ETag: "<version>"`), `PUT /api/documents/{id}` (controle otimista via `@Version` e cabeçalho opcional `If-Match`, retornando `409 Conflict` em escrita concorrente ou versão obsoleta), `POST /api/documents/{id}/reindex`, `POST /api/documents/reindex-all`, `DELETE /api/documents/{id}`.
- **Deduplicação:** baseada em `SHA-256(title + "\n" + normalizedContent)`. O mesmo texto enviado com o mesmo título retorna o documento existente (`200 OK`, `deduplicated=true`); o mesmo texto enviado com outro título cria um documento separado (`deduplicated=false`).
- **Validação de upload (`/api/documents/upload`):** exige nome de arquivo válido sem path traversal (`..`, `/`, `\`) → `400 Bad Request`, extensão na allowlist (`.txt`, `.md`, `.markdown`, `.csv`) e conteúdo UTF-8 estrito sem bytes nulos (`0x00`) → `415 Unsupported Media Type`, e tamanho máximo de 2 MB → `413 Payload Too Large`.
- **Busca e Q&A:** `POST /api/search`, `POST /api/qa/ask`, `GET /api/qa/history?answered=true|false`, `GET /api/qa/history/{id}`.
- **Ollama opcional (`LLM_PROVIDER=ollama`):** timeout configurável, `503 Service Unavailable` (`ProblemDetail`) em falha/indisponibilidade, fallback extrativo opt-in (`OLLAMA_FALLBACK_TO_EXTRACTIVE=true`), e detecção de recusa tanto pelo token `INSUFFICIENT_EVIDENCE` quanto por recusas em linguagem natural sem citação (ex.: `"I can't answer that"`).

### Avaliação de busca: calibração separada, conjunto cego ampliado e curva de limiares

A suíte `SyntheticRetrievalEvaluationTest` compara **`tfidf` (baseline)** e **`hybrid` (BM25 + LightStemmer PT/EN + title boost + char 4-gram + cobertura IDF)** sem misturar calibração e avaliação:

1. **Conjunto de calibração (5 docs, 12 perguntas: 6 respondíveis + 6 fora de escopo plausíveis):** varre limiares de `0.08` a `0.40` (passo `0.02`) e escolhe o ponto médio da faixa ótima (máxima margem) para cada estratégia:
   - `tfidf` calibrado em **`0.34`** (`R@1=1.000`, `RefusalAcc=1.000`, `HMean=1.000`)
   - `hybrid` calibrado em **`0.20`** (`R@1=1.000`, `RefusalAcc=1.000`, `HMean=1.000`)
2. **Conjunto cego / held-out (10 docs fictícios em 5 pares confusores, 30 perguntas: 14 respondíveis com paráfrases + 16 fora de escopo plausíveis com vocabulário corporativo):**

#### Resultado com os limiares calibrados na calibração

| Estratégia (limiar calibrado) | `Recall@1` | `Recall@3` | `MRR` | `Refusal Accuracy` (16 OOS) | `False Refusal Rate` (14 resp.) | `HMean (R@1, RefAcc)` |
|---|---|---|---|---|---|---|
| `tfidf` (`@ 0.34`) | `0.643` (9/14) | `0.643` (9/14) | `0.643` | `0.875` (14/16) | `0.357` (5/14) | `0.741` |
| `hybrid` (`@ 0.20`) | `0.786` (11/14) | `0.786` (11/14) | `0.786` | `0.938` (15/16) | `0.214` (3/14) | `0.855` |

#### Curva de varredura de limiares no conjunto cego (30 perguntas)

| Limiar | `tfidf` `R@1` | `tfidf` `R@3` | `tfidf` `RefAcc` | `tfidf` `FalseRef` | `hybrid` `R@1` | `hybrid` `R@3` | `hybrid` `RefAcc` | `hybrid` `FalseRef` |
|---|---|---|---|---|---|---|---|---|
| `0.14` | `0.857` | `0.929` | `0.125` | `0.071` | `0.857` | `0.857` | `0.625` | `0.143` |
| `0.17` | `0.857` | `0.857` | `0.125` | `0.071` | `0.857` | `0.857` | `0.813` | `0.143` |
| `0.20` | `0.857` | `0.857` | `0.688` | `0.143` | `0.786` | `0.786` | `0.938` | `0.214` |
| `0.24` | `0.857` | `0.857` | `0.688` | `0.143` | `0.643` | `0.643` | `1.000` | `0.357` |
| `0.28` | `0.714` | `0.714` | `0.813` | `0.286` | `0.571` | `0.571` | `1.000` | `0.429` |

**O que os números sustentam:**
- Mesmo ajustando o limiar do `tfidf` manualmente no conjunto cego (`@ 0.20–0.24`), ele atinge `R@1=0.857` com `RefAcc=0.688` (11/16 recusas corretas), enquanto `hybrid @ 0.17` mantém o mesmo `R@1=0.857` com `RefAcc=0.813` (13/16, +2 recusas corretas em 16 consultas).
- Além disso, o limiar calibrado do `tfidf` (`0.34`) transfere pior do corpus de calibração (5 docs) para o corpus cego (10 docs) (`HMean 0.741` vs `0.855` do `hybrid`).
- Por outro lado, em limiares altos (`0.24–0.28`), o `hybrid` perde recall mais rápido que o `tfidf`, e **ambos** continuam errando paráfrases sem vocabulário em comum (`FalseRef = 0.143–0.214`) porque não usam embeddings densos.

### Como rodar os testes sem Docker e sem rede (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
```

### Como subir com PostgreSQL via Docker Compose (PowerShell 5.1)

1. Copie `.env.example` para `.env` (opcional — há defaults locais de dev) e suba o stack:
```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

2. Exercite a API (exemplo independente do conjunto cego de avaliação):
```powershell
Invoke-RestMethod -Uri http://localhost:8085/actuator/health

$doc = @{
  title = "Release Freeze Calendar"
  sourceName = "release-freeze.md"
  content = "Production deployments are frozen from December 20 through January 3 every year. Emergency hotfixes during the freeze require VP Engineering sign-off and a rollback plan."
} | ConvertTo-Json

Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/documents `
  -ContentType "application/json" -Body $doc

# Pergunta respondível (cita fonte [1] e grava histórico)
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "Who must approve an emergency hotfix during the release freeze?" } | ConvertTo-Json)

# Pergunta fora de escopo (recusada pelo retrieval-gate)
Invoke-RestMethod -Method Post -Uri http://localhost:8085/api/qa/ask `
  -ContentType "application/json" `
  -Body (@{ question = "What is the reimbursement limit for international conference flights?" } | ConvertTo-Json)

# Consultar histórico persistido com citações
Invoke-RestMethod -Uri "http://localhost:8085/api/qa/history?page=0&size=10"
```

3. Derrube apenas este projeto:
```powershell
docker compose down -v
```

### Modo Ollama local (opcional, PowerShell 5.1)

Com o Ollama ativo em `127.0.0.1:11434` e um modelo já instalado (ex.: `llama3.1:8b`):
```powershell
$env:LLM_PROVIDER = "ollama"
$env:OLLAMA_BASE_URL = "http://127.0.0.1:11434"
$env:OLLAMA_MODEL = "llama3.1:8b"
$env:OLLAMA_FALLBACK_TO_EXTRACTIVE = "false"
.\mvnw.cmd -B package -DskipTests
java -jar target\doc-qa-assistant-1.0.0.jar
```

### Limitações declaradas

- **Sem embeddings densos:** paráfrases sem termos em comum ainda geram falsas recusas em ambas as estratégias (`tfidf` e `hybrid`); semântica profunda exige embeddings + índice vetorial (`pgvector`).
- **Ranqueamento em memória sobre chunks `READY`:** adequado para bases pequenas e médias; corpora grandes exigiriam busca full-text no banco (`tsvector`) ou motor dedicado.
- **Formato de entrada:** apenas texto UTF-8 / Markdown / CSV; binários, PDF e DOCX são rejeitados com `415`.
- **Processamento assíncrono em memória (`ThreadPoolTaskExecutor`):** queda da JVM durante `PROCESSING` exige reindexação via `POST /api/documents/{id}/reindex`.
- **Ollama em Docker:** se o Ollama escutar apenas em `127.0.0.1` no host, rode o jar no host ou exponha o Ollama na interface esperada pelo container.
- **Sem autenticação/autorização:** foco no pipeline de ingestão, recuperação, recusa e auditoria.

---

## English

**Spring Boot 3.5 (Java 21)** grounded **Document Q&A (RAG)** service with **PostgreSQL + Flyway**, **Docker Compose**, full **document lifecycle** (create, `SHA-256(title + content)` deduplication, paginated listing/filtering, chunk inspection, optimistic locking via `@Version` + `ETag`/`If-Match` `409`, reindex, delete), **asynchronous ingestion (`PENDING → PROCESSING → READY | FAILED`)**, **strict UTF-8 upload validation (`400`/`415`/`413`)**, **fair threshold-calibrated comparison between TF-IDF baseline and Hybrid BM25**, **persisted Q&A history with citations**, and **optional local Ollama integration**.

### Held-out benchmark (10 docs in 5 confusable pairs, 30 queries: 14 answerable + 16 plausible OOS)

Thresholds calibrated strictly on a separate 5-doc / 12-query calibration set:
- `tfidf` (`@ 0.34`): `R@1=0.643`, `R@3=0.643`, `RefusalAcc=0.875`, `FalseRefusal=0.357`, `HMean=0.741`
- `hybrid` (`@ 0.20`): `R@1=0.786`, `R@3=0.786`, `RefusalAcc=0.938`, `FalseRefusal=0.214`, `HMean=0.855`
- Best held-out sweep points: `tfidf @ 0.20–0.24` (`R@1=0.857`, `RefAcc=0.688`) vs `hybrid @ 0.17` (`R@1=0.857`, `RefAcc=0.813`) and `hybrid @ 0.20` (`R@1=0.786`, `RefAcc=0.938`).

### Running tests & Docker Compose (PowerShell 5.1)

```powershell
.\mvnw.cmd -B clean verify
docker compose up -d --build
docker compose down -v
```

### Declared limitations

- **No dense vector embeddings:** pure paraphrases with zero shared vocabulary still cause false refusals in both retrievers.
- **In-memory scoring over `READY` chunks; plain UTF-8 text/Markdown/CSV only; in-process `@Async` executor; no auth layer.**

## License

MIT — Copyright (c) 2026 EaRHickenbick. See [LICENSE](LICENSE).
