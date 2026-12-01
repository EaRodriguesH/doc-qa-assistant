package com.portfolio.docqa.service;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;
import com.portfolio.docqa.repository.DocumentChunkRepository;
import com.portfolio.docqa.repository.DocumentRepository;
import com.portfolio.docqa.retrieval.TextChunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class DocumentIndexingWorker {

    private static final Logger log = LoggerFactory.getLogger(DocumentIndexingWorker.class);

    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;
    private final TextChunker chunker;

    public DocumentIndexingWorker(DocumentRepository documentRepository,
                                  DocumentChunkRepository chunkRepository,
                                  TextChunker chunker) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunker = chunker;
    }

    @Async("ingestionExecutor")
    public void indexAsync(UUID documentId) {
        indexSynchronously(documentId);
    }

    @Transactional
    public void indexSynchronously(UUID documentId) {
        DocumentEntity doc = documentRepository.findById(documentId).orElse(null);
        if (doc == null) {
            return;
        }
        try {
            doc.markProcessing(Instant.now());
            documentRepository.saveAndFlush(doc);

            chunkRepository.deleteByDocumentId(documentId);
            chunkRepository.flush();

            List<TextChunker.ChunkSlice> slices = chunker.split(doc.getRawContent());
            if (slices.isEmpty()) {
                doc.markFailed("Document produced zero indexable chunks", Instant.now());
                documentRepository.save(doc);
                return;
            }
            Instant now = Instant.now();
            List<DocumentChunkEntity> entities = slices.stream()
                    .map(s -> new DocumentChunkEntity(documentId, s.index(), s.startOffset(), s.endOffset(), s.content(), now))
                    .toList();
            chunkRepository.saveAll(entities);
            doc.markReady(entities.size(), now);
            documentRepository.save(doc);
            log.debug("Indexed document {} into {} chunks", documentId, entities.size());
        } catch (Exception ex) {
            log.warn("Async indexing failed for document {}: {}", documentId, ex.getMessage());
            doc.markFailed("Indexing failed: " + ex.getMessage(), Instant.now());
            documentRepository.save(doc);
        }
    }
}
