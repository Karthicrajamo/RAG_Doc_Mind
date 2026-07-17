package com.docmind.document;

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

    private final DocumentService documentService;

    public record DocumentDto(UUID id, String filename, String status,
                              int chunkCount, long sizeBytes) {
        static DocumentDto from(DocumentEntity e) {
            return new DocumentDto(e.getId(), e.getFilename(),
                    e.getStatus().name(), e.getChunkCount(), e.getSizeBytes());
        }
    }

    /**
     * Upload a document. Returns immediately; ingestion runs async.
     * Filenames must be unique — uploading a name that already exists yields 409.
     */
    @PostMapping
    public ResponseEntity<DocumentDto> upload(@RequestParam("file") MultipartFile file)
            throws IOException {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }

        DocumentEntity doc = documentService.upload(file);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DocumentDto.from(doc));
    }

    @ExceptionHandler(DuplicateFilenameException.class)
    public ResponseEntity<String> handleDuplicateFilename(DuplicateFilenameException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }

    @GetMapping
    public List<DocumentDto> list() {
        return documentService.listAll().stream().map(DocumentDto::from).toList();
    }

    /** Poll this from the frontend to show PENDING -> PROCESSING -> READY. */
    @GetMapping("/{id}")
    public ResponseEntity<DocumentDto> get(@PathVariable UUID id) {
        return documentService.findById(id)
                .map(d -> ResponseEntity.ok(DocumentDto.from(d)))
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        documentService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
