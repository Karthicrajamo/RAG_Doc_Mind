# DocMind: RAG Document Q&A (Spring Boot + Spring AI + pgvector)

Upload PDFs, Word files or text, ask questions in plain English, and get answers that stream in token by token, with `[n]` citations that point to the exact passages they came from. If nothing in your documents is relevant enough, DocMind says so instead of guessing.

**Stack:** Java 21 · Spring Boot 3.4 · **Spring AI 1.0** · PostgreSQL 16 + **pgvector** (HNSW, cosine) · Apache Tika · Reactor / SSE · Docker Compose
**Models:** `meta/llama-3.1-8b-instruct` for answers and `baai/bge-m3` (1024-dim) for embeddings, both through NVIDIA's OpenAI-compatible API. Any OpenAI-compatible provider is a config change.

---

## How it works

```mermaid
flowchart LR
  subgraph Write path
    U[POST /api/documents] -->|202 Accepted<br/>status PENDING| DC[DocumentController]
    DC -->|@Async ingestionExecutor| IS[IngestionService]
    IS --> T[Tika: extract text<br/>PDF · DOCX · TXT · HTML]
    T --> S[TokenTextSplitter<br/>~500-token chunks]
    S --> E[Embed with BGE-M3]
    E --> V[(pgvector<br/>HNSW · cosine)]
    IS -->|PROCESSING → READY / FAILED| DB[(documents table)]
  end
  subgraph Read path
    Q[POST /api/chat] --> R[RagService.retrieve<br/>top-k 5 · threshold 0.40<br/>optional documentId filter]
    R --> V
    R -->|no chunk passes| NF[&quot;Couldn't find it in your documents&quot;]
    R --> P[Grounded prompt<br/>numbered excerpts]
    P --> L[Llama 3.1 8B]
    L -->|SSE: sources → token… → done| C[Client]
  end
```

**Write path.** An upload is saved as `PENDING` and the request returns `202 Accepted` straight away. A dedicated thread pool (`ingest-*`, 2–4 threads, queue of 50) extracts the text with Tika, splits it into ~500-token chunks, tags each chunk with `documentId`, `filename` and `chunkIndex`, embeds it and writes it to pgvector. The document moves to `READY`, or to `FAILED` with the error message.

**Read path.** The question is embedded and matched against the stored chunks (top 5, minimum similarity 0.40, optionally scoped to one document). The chunks are numbered and placed in a system prompt that only allows answers from that context. The answer streams back as Server-Sent Events. The `sources` event arrives first, so a UI can show citations before the first token.

---

## Quick start

**Requirements:** Java 21, Maven, Docker, and an API key for an OpenAI-compatible provider (the defaults use NVIDIA's free endpoint).

```bash
# 1. Start Postgres with pgvector
docker compose up -d

# 2. Provide the model API key
export NVIDIA_API_KEY=nvapi-...        # Windows PowerShell: $env:NVIDIA_API_KEY="nvapi-..."

# 3. Run
mvn spring-boot:run                    # http://localhost:8080
```

Spring AI creates the `vector_store` table and its HNSW index on first start.

### Try it

```bash
# Upload: returns 202 and the document id
curl -F "file=@handbook.pdf" http://localhost:8080/api/documents

# Poll until READY
curl http://localhost:8080/api/documents/<id>

# Ask across all documents (streams)
curl -N -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"question": "What is the refund policy?"}'

# Ask about one document only
curl -N -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"question": "Summarise section 3", "documentId": "<id>"}'
```

---

## API

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/documents` | Upload a file (multipart field `file`, up to 25 MB). Returns `202` and the document id. A duplicate filename is rejected. |
| `GET` | `/api/documents` | List documents with status and chunk count. |
| `GET` | `/api/documents/{id}` | Status: `PENDING` → `PROCESSING` → `READY` or `FAILED`. |
| `DELETE` | `/api/documents/{id}` | Delete a document record. |
| `POST` | `/api/chat` | Body `{"question": "...", "documentId": "optional-uuid"}`. SSE stream: `sources`, then `token` events, then `done`. |

---

## Configuration (`src/main/resources/application.properties`)

| Property | Default | Purpose |
|---|---|---|
| `spring.ai.openai.base-url` | `https://integrate.api.nvidia.com` | any OpenAI-compatible endpoint (OpenAI, Ollama, vLLM, OpenRouter) |
| `spring.ai.openai.api-key` | `${NVIDIA_API_KEY}` | read from the environment, never committed |
| `spring.ai.openai.chat.options.model` | `meta/llama-3.1-8b-instruct` | answer model, temperature 0.2 |
| `spring.ai.openai.embedding.options.model` | `baai/bge-m3` | embedding model |
| `spring.ai.vectorstore.pgvector.dimensions` | `1024` | must match the embedding model |
| `docmind.ingestion.chunk-size-tokens` | `500` | chunk size |
| `docmind.rag.top-k` | `5` | excerpts sent to the model |
| `docmind.rag.similarity-threshold` | `0.40` | weaker matches are dropped |

---

## Design decisions

- **Async ingestion with status tracking.** Parsing and embedding a large PDF can take seconds to minutes. Doing it on the request thread would tie up the server and time out clients, so uploads return `202` at once and a bounded executor does the work. A bounded queue means a burst of uploads waits instead of exhausting memory.
- **~500-token chunks.** Small chunks retrieve precisely; large chunks keep enough context to answer. 500 tokens with five excerpts keeps the prompt well inside an 8B model's context window.
- **HNSW index, cosine distance.** Approximate nearest-neighbour search stays fast as the corpus grows, without a full scan.
- **Similarity threshold and an explicit "not found".** If no chunk scores at least 0.40, the model is never called and the user is told nothing relevant was found. This is the main defence against confident answers built from unrelated text.
- **Grounded prompt with numbered sources.** The system prompt allows only the supplied excerpts and asks for `[n]` citations matching the `sources` event, so every claim can be checked.
- **Sources first, then tokens.** Sending citations before the answer lets a UI show where the answer comes from while it is still streaming.
- **Metadata filtering.** Each chunk carries its `documentId`, so retrieval can be limited to one file with a pgvector filter expression.
- **Provider-agnostic.** Spring AI's OpenAI client talks to any OpenAI-compatible API, so switching from NVIDIA-hosted Llama to OpenAI, Ollama or vLLM changes configuration, not code.

---

## Project layout

```
src/main/java/com/docmind/
├── DocMindApplication.java
├── document/    DocumentController, DocumentService, DocumentEntity, DocumentRepository, DuplicateFilenameException
├── ingestion/   IngestionService (Tika → TokenTextSplitter → embeddings → pgvector, @Async)
├── chat/        ChatController (SSE), ChatService, RagService (retrieve + grounded streaming answer)
└── config/      AppConfig (ingestion thread pool, CORS)
```

---

## Roadmap

- [ ] Web UI: upload, streaming chat and a citation panel
- [ ] Delete a document's vectors when the document is deleted
- [ ] Multi-turn conversations with query rewriting
- [ ] Auth with Spring Security and JWT
- [ ] Retrieval evaluation harness (hit rate and answer faithfulness on a labelled set)
- [ ] Dockerfile and a full docker-compose deployment
