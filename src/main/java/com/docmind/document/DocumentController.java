package com.docmind.document;

import com.docmind.ingestion.IngestionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/documents")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentRepository documentRepository;
    private final IngestionService ingestionService;

    public record DocumentDto(UUID id, String filename, String status,
                              int chunkCount, long sizeBytes) {
        static DocumentDto from(DocumentEntity e) {
            return new DocumentDto(e.getId(), e.getFilename(),
                    e.getStatus().name(), e.getChunkCount(), e.getSizeBytes());
        }
    }

    /** Upload a document. Returns immediately; ingestion runs async. */
    @PostMapping
    public ResponseEntity<DocumentDto> upload(@RequestParam("file") MultipartFile file)
            throws IOException {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }

        DocumentEntity doc = new DocumentEntity();
        doc.setFilename(file.getOriginalFilename());
        doc.setContentType(file.getContentType());
        doc.setSizeBytes(file.getSize());
        doc = documentRepository.save(doc);

        ingestionService.ingest(doc.getId(), file.getBytes(), doc.getFilename());

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DocumentDto.from(doc));
    }

    @GetMapping
    public List<DocumentDto> list() {
        return documentRepository.findAll().stream().map(DocumentDto::from).toList();
    }

    /** Poll this from the frontend to show PENDING -> PROCESSING -> READY. */
    @GetMapping("/{id}")
    public ResponseEntity<DocumentDto> get(@PathVariable UUID id) {
        return documentRepository.findById(id)
                .map(d -> ResponseEntity.ok(DocumentDto.from(d)))
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        documentRepository.deleteById(id);
        // Note: also delete vectors via vectorStore.delete(filterExpression) — add later
        return ResponseEntity.noContent().build();
    }
}
