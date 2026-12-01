package com.portfolio.docqa.service;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;
import com.portfolio.docqa.llm.AnswerGenerator;
import com.portfolio.docqa.repository.DocumentChunkRepository;
import com.portfolio.docqa.repository.DocumentRepository;
import com.portfolio.docqa.retrieval.TextChunker;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import com.portfolio.docqa.web.DocQaDtos;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class DocumentQaService {

    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;
    private final TextChunker chunker;
    private final TfIdfSimilarityEngine similarityEngine;
    private final AnswerGenerator answerGenerator;
    private final int defaultTopK;
    private final double defaultMinScore;

    public DocumentQaService(DocumentRepository documentRepository,
                             DocumentChunkRepository chunkRepository,
                             TextChunker chunker,
                             TfIdfSimilarityEngine similarityEngine,
                             AnswerGenerator answerGenerator,
                             @Value("${app.retrieval.top-k:3}") int defaultTopK,
                             @Value("${app.retrieval.min-score:0.14}") double defaultMinScore) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunker = chunker;
        this.similarityEngine = similarityEngine;
        this.answerGenerator = answerGenerator;
        this.defaultTopK = defaultTopK;
        this.defaultMinScore = defaultMinScore;
    }

    @Transactional
    public DocQaDtos.DocumentResponse ingest(String title, String sourceName, String content) {
        String normalizedContent = content.replace("\r\n", "\n").trim();
        if (normalizedContent.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Document content cannot be blank");
        }
        String hash = sha256(title.trim() + "\n" + normalizedContent);
        var existing = documentRepository.findByContentHash(hash);
        if (existing.isPresent()) {
            return toDocResponse(existing.get());
        }

        List<TextChunker.ChunkSlice> slices = chunker.split(normalizedContent);
        Instant now = Instant.now();
        UUID docId = UUID.randomUUID();
        String effectiveSource = (sourceName == null || sourceName.isBlank()) ? title.trim() : sourceName.trim();

        DocumentEntity doc = new DocumentEntity(
                docId,
                title.trim(),
                effectiveSource,
                hash,
                normalizedContent.length(),
                slices.size(),
                now
        );
        documentRepository.save(doc);

        List<DocumentChunkEntity> chunkEntities = slices.stream()
                .map(s -> new DocumentChunkEntity(docId, s.index(), s.startOffset(), s.endOffset(), s.content(), now))
                .toList();
        chunkRepository.saveAll(chunkEntities);

        return toDocResponse(doc);
    }

    @Transactional(readOnly = true)
    public List<DocQaDtos.DocumentResponse> listDocuments() {
        return documentRepository.findAll().stream().map(this::toDocResponse).toList();
    }

    @Transactional
    public void deleteDocument(UUID documentId) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId);
        }
        chunkRepository.deleteByDocumentId(documentId);
        documentRepository.deleteById(documentId);
    }

    @Transactional(readOnly = true)
    public List<DocQaDtos.CitationResponse> search(String query, Integer topKOverride, Double minScoreOverride) {
        int topK = topKOverride != null ? topKOverride : defaultTopK;
        double minScore = minScoreOverride != null ? minScoreOverride : defaultMinScore;
        List<TfIdfSimilarityEngine.ScoredChunk> hits = retrieve(query, topK, minScore);
        return toCitations(hits);
    }

    @Transactional(readOnly = true)
    public DocQaDtos.AskResponse ask(String question, Integer topKOverride, Double minScoreOverride) {
        int topK = topKOverride != null ? topKOverride : defaultTopK;
        double minScore = minScoreOverride != null ? minScoreOverride : defaultMinScore;
        List<TfIdfSimilarityEngine.ScoredChunk> hits = retrieve(question, topK, minScore);

        if (hits.isEmpty()) {
            return new DocQaDtos.AskResponse(
                    question,
                    false,
                    null,
                    "Insufficient evidence in indexed documents to answer this question.",
                    "retrieval-gate",
                    List.of()
            );
        }

        AnswerGenerator.GenerationResult generated = answerGenerator.generate(question, hits);
        if (!generated.answered()) {
            return new DocQaDtos.AskResponse(
                    question,
                    false,
                    null,
                    generated.refusalReason(),
                    generated.providerName(),
                    List.of()
            );
        }
        return new DocQaDtos.AskResponse(
                question,
                true,
                generated.answer(),
                null,
                generated.providerName(),
                toCitations(hits)
        );
    }

    private List<TfIdfSimilarityEngine.ScoredChunk> retrieve(String query, int topK, double minScore) {
        List<DocumentChunkEntity> allChunks = chunkRepository.findAll();
        if (allChunks.isEmpty()) {
            return List.of();
        }
        Map<UUID, DocumentEntity> docs = documentRepository.findAll().stream()
                .collect(Collectors.toMap(DocumentEntity::getId, d -> d));
        return similarityEngine.search(query, allChunks, docs, topK, minScore);
    }

    private List<DocQaDtos.CitationResponse> toCitations(List<TfIdfSimilarityEngine.ScoredChunk> hits) {
        List<DocQaDtos.CitationResponse> citations = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            TfIdfSimilarityEngine.ScoredChunk h = hits.get(i);
            citations.add(new DocQaDtos.CitationResponse(
                    i + 1,
                    h.documentId(),
                    h.documentTitle(),
                    h.sourceName(),
                    h.chunkIndex(),
                    h.score(),
                    h.content()
            ));
        }
        return citations;
    }

    private DocQaDtos.DocumentResponse toDocResponse(DocumentEntity d) {
        return new DocQaDtos.DocumentResponse(
                d.getId(), d.getTitle(), d.getSourceName(), d.getCharCount(), d.getChunkCount(), d.getCreatedAt());
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
