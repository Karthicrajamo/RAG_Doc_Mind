package com.docmind.document;

import com.docmind.ingestion.IngestionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service for the document lifecycle.
 *
 * Owns the "write path" orchestration that used to live in the controller:
 * persist a metadata row, then hand the bytes to async ingestion. The
 * controller is left to translate results into HTTP responses.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DocumentService {

    private final DocumentRepository documentRepository;
    private final IngestionService ingestionService;

    /**
     * Register an uploaded file and kick off ingestion.
     *
     * Saves the document metadata (status PENDING) and returns immediately;
     * embedding + storage happens asynchronously in {@link IngestionService}.
     */
    public DocumentEntity upload(MultipartFile file) throws IOException {
        String filename = file.getOriginalFilename();
        if (documentRepository.existsByFilename(filename)) {
            throw new DuplicateFilenameException(filename);
        }

        DocumentEntity doc = new DocumentEntity();
        doc.setFilename(filename);
        doc.setContentType(file.getContentType());
        doc.setSizeBytes(file.getSize());
        doc = documentRepository.save(doc);

        ingestionService.ingest(doc.getId(), file.getBytes(), doc.getFilename());
        log.debug("Registered document {} ('{}') for ingestion", doc.getId(), doc.getFilename());

        return doc;
    }

    public List<DocumentEntity> listAll() {
        return documentRepository.findAll();
    }

    public Optional<DocumentEntity> findById(UUID id) {
        return documentRepository.findById(id);
    }

    public void delete(UUID id) {
        documentRepository.deleteById(id);
        // Note: also delete vectors via vectorStore.delete(filterExpression) — add later
    }
}
