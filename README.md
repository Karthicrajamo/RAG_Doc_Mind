# DocMind — RAG-based Document Q&A Platform

Upload documents, ask questions, get AI answers grounded in your files with citations.

**Stack:** Spring Boot 3.4 · Spring AI 1.0 · PostgreSQL + pgvector · OpenAI (chat + embeddings) · Next.js frontend (phase 2)

## Architecture

```
                        ┌─────────────────────────────────────────┐
  Upload ──────────────▶│ DocumentController                      │
                        │   save metadata (PENDING)               │
                        │   trigger async ingestion ──────────┐   │
                        └─────────────────────────────────────┼───┘
                                                              ▼
                        ┌─────────────────────────────────────────┐
                        │ IngestionService (background thread)    │
                        │   Tika text extraction                  │
                        │   TokenTextSplitter (~500 tokens/chunk) │
                        │   embed chunks → pgvector               │
                        │   status → READY                        │
                        └─────────────────────────────────────────┘

  Question ────────────▶┌─────────────────────────────────────────┐
                        │ ChatController (SSE stream)             │
                        │   RagService.retrieve()                 │
                        │     embed question → similarity search  │
                        │   RagService.streamAnswer()             │
                        │     grounded prompt + [n] citations     │
                        └─────────────────────────────────────────┘
```

## Getting started

**Prereqs:** Java 21, Maven, Docker, an OpenAI API key.

```bash
# 1. Start Postgres with pgvector
docker compose up -d

# 2. Set your API key
export OPENAI_API_KEY=sk-...

# 3. Run
./mvnw spring-boot:run
```

Spring AI auto-creates the `vector_store` table (with HNSW index) on first run.

## API

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/documents` | Upload a file (multipart, field `file`). Returns 202 + document id. |
| GET | `/api/documents` | List all documents with status. |
| GET | `/api/documents/{id}` | Poll processing status (PENDING → PROCESSING → READY). |
| DELETE | `/api/documents/{id}` | Delete a document record. |
| POST | `/api/chat` | Body: `{"question": "...", "documentId": "optional-uuid"}`. Returns SSE stream: `sources` event, then `token` events, then `done`. |

### Quick test

```bash
# Upload
curl -F "file=@mydoc.pdf" http://localhost:8080/api/documents

# Ask (streams)
curl -N -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"question": "What is this document about?"}'
```

## Design decisions (interview talking points)

- **Async ingestion with status tracking** — uploads return in milliseconds
  (202 Accepted); parsing + embedding happen on a dedicated thread pool.
  The frontend polls status. This is the same pattern used for any
  long-running job in production systems.
- **Token-based chunking (~500 tokens)** — balances retrieval precision
  (small chunks) against context coherence (large chunks).
- **HNSW index with cosine distance** — approximate nearest-neighbor search
  keeps retrieval fast as the corpus grows.
- **Similarity threshold** — chunks below 0.60 relevance are discarded, so
  the model says "not found" instead of hallucinating from weak matches.
- **SSE streaming** — tokens render as they're generated; the `sources`
  event arrives first so the UI can show citations immediately.
- **Metadata filtering** — retrieval can be scoped to a single document via
  pgvector metadata filters.

## Roadmap

- [ ] Phase 2: Next.js frontend (upload UI, streaming chat, citation panel)
- [ ] Delete vectors when a document is deleted
- [ ] Conversation history (multi-turn RAG with query rewriting)
- [ ] Auth (Spring Security + JWT)
- [ ] Dockerfile + full docker-compose deployment
- [ ] Evaluation harness (measure retrieval hit-rate)
