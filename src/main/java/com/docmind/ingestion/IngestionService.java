package com.docmind.ingestion;

import com.docmind.document.DocumentEntity;
import com.docmind.document.DocumentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The heart of the RAG "write path":
 *   file bytes -> extracted text -> token-based chunks -> embeddings -> pgvector
 *
 * Runs on a dedicated executor so uploads return instantly and the
 * heavy lifting happens in the background (status is tracked on the entity).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IngestionService {

    private final DocumentRepository documentRepository;
    private final VectorStore vectorStore;

    @Async("ingestionExecutor")
    public void ingest(UUID documentId, byte[] fileBytes, String filename) {
        DocumentEntity doc = documentRepository.findById(documentId).orElseThrow();
        doc.setStatus(DocumentEntity.Status.PROCESSING);
        documentRepository.save(doc);

        try {
            // 1. Extract text (Tika handles PDF, DOCX, TXT, HTML, ...)
            var resource = new ByteArrayResource(fileBytes) {
                @Override
                public String getFilename() {
                    return filename; // helps Tika detect the format
                }
            };
            List<Document> rawDocs = new TikaDocumentReader(resource).get();

            // 2. Split into ~500-token chunks with overlap-aware splitting
            TokenTextSplitter splitter = TokenTextSplitter.builder()
                    .withChunkSize(500)
                    .build();
            List<Document> chunks = splitter.apply(rawDocs);

            // 3. Attach metadata so we can filter retrieval by document
            for (int i = 0; i < chunks.size(); i++) {
                chunks.get(i).getMetadata().putAll(Map.of(
                        "documentId", documentId.toString(),
                        "filename", filename,
                        "chunkIndex", i
                ));
            }

            // 4. Embed + store (Spring AI calls the embedding model internally)
            vectorStore.add(chunks);

            doc.setChunkCount(chunks.size());
            doc.setStatus(DocumentEntity.Status.READY);
            doc.setProcessedAt(Instant.now());
            log.info("Ingested '{}' -> {} chunks", filename, chunks.size());
        } catch (Exception e) {
            log.error("Ingestion failed for '{}'", filename, e);
            doc.setStatus(DocumentEntity.Status.FAILED);
            doc.setErrorMessage(e.getMessage());
        }
        documentRepository.save(doc);
    }
}
