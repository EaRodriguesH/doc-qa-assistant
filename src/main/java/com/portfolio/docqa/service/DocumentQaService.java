package com.portfolio.docqa.service;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;
import com.portfolio.docqa.domain.DocumentStatus;
import com.portfolio.docqa.domain.QaHistoryCitationEntity;
import com.portfolio.docqa.domain.QaHistoryEntity;
import com.portfolio.docqa.llm.AnswerGenerator;
import com.portfolio.docqa.repository.DocumentChunkRepository;
import com.portfolio.docqa.repository.DocumentRepository;
import com.portfolio.docqa.repository.QaHistoryCitationRepository;
import com.portfolio.docqa.repository.QaHistoryRepository;
import com.portfolio.docqa.retrieval.ChunkRetriever;
import com.portfolio.docqa.retrieval.TextChunker;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import com.portfolio.docqa.web.DocQaDtos;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DocumentQaService {

    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;
    private final QaHistoryRepository historyRepository;
    private final QaHistoryCitationRepository historyCitationRepository;
    private final TextChunker chunker;
    private final Map<String, ChunkRetriever> retrieversByName;
    private final AnswerGenerator answerGenerator;
    private final DocumentIndexingWorker indexingWorker;
    private final TransactionTemplate transactionTemplate;
    private final String defaultStrategy;
    private final int defaultTopK;
    private final double minScoreTfIdf;
    private final double minScoreHybrid;

    public DocumentQaService(DocumentRepository documentRepository,
                             DocumentChunkRepository chunkRepository,
                             QaHistoryRepository historyRepository,
                             QaHistoryCitationRepository historyCitationRepository,
                             TextChunker chunker,
                             List<ChunkRetriever> retrievers,
                             AnswerGenerator answerGenerator,
                             DocumentIndexingWorker indexingWorker,
                             TransactionTemplate transactionTemplate,
                             @Value("${app.retrieval.default-strategy:hybrid}") String defaultStrategy,
                             @Value("${app.retrieval.top-k:3}") int defaultTopK,
                             @Value("${app.retrieval.min-score-tfidf:0.14}") double minScoreTfIdf,
                             @Value("${app.retrieval.min-score-hybrid:0.17}") double minScoreHybrid) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.historyRepository = historyRepository;
        this.historyCitationRepository = historyCitationRepository;
        this.chunker = chunker;
        this.retrieversByName = retrievers.stream()
                .collect(Collectors.toMap(r -> r.strategyName().toLowerCase(Locale.ROOT), Function.identity()));
        this.answerGenerator = answerGenerator;
        this.indexingWorker = indexingWorker;
        this.transactionTemplate = transactionTemplate;
        this.defaultStrategy = defaultStrategy.toLowerCase(Locale.ROOT);
        this.defaultTopK = defaultTopK;
        this.minScoreTfIdf = minScoreTfIdf;
        this.minScoreHybrid = minScoreHybrid;
    }

    @Transactional
    public DocQaDtos.DocumentResponse ingest(String title, String sourceName, String content) {
        String normalizedContent = normalizeContent(content);
        String cleanTitle = title.trim();
        String hash = sha256(cleanTitle + "\n" + normalizedContent);
        var existing = documentRepository.findByContentHash(hash);
        if (existing.isPresent()) {
            return toDocResponse(existing.get(), true);
        }

        List<TextChunker.ChunkSlice> slices = chunker.split(normalizedContent);
        Instant now = Instant.now();
        UUID docId = UUID.randomUUID();
        String effectiveSource = (sourceName == null || sourceName.isBlank()) ? cleanTitle : sourceName.trim();

        DocumentEntity doc = new DocumentEntity(
                docId, cleanTitle, effectiveSource, hash, normalizedContent,
                DocumentStatus.READY, slices.size(), now);
        documentRepository.save(doc);

        List<DocumentChunkEntity> chunkEntities = slices.stream()
                .map(s -> new DocumentChunkEntity(docId, s.index(), s.startOffset(), s.endOffset(), s.content(), now))
                .toList();
        chunkRepository.saveAll(chunkEntities);

        return toDocResponse(doc, false);
    }

    public DocQaDtos.DocumentResponse ingestAsync(String title, String sourceName, String content) {
        String normalizedContent = normalizeContent(content);
        String cleanTitle = title.trim();
        String hash = sha256(cleanTitle + "\n" + normalizedContent);
        String effectiveSource = (sourceName == null || sourceName.isBlank()) ? cleanTitle : sourceName.trim();

        DocQaDtos.DocumentResponse created = transactionTemplate.execute(status -> {
            var existing = documentRepository.findByContentHash(hash);
            if (existing.isPresent()) {
                return toDocResponse(existing.get(), true);
            }
            Instant now = Instant.now();
            UUID docId = UUID.randomUUID();
            DocumentEntity doc = new DocumentEntity(
                    docId, cleanTitle, effectiveSource, hash, normalizedContent,
                    DocumentStatus.PENDING, 0, now);
            documentRepository.saveAndFlush(doc);
            return toDocResponse(doc, false);
        });

        if (created != null && !created.deduplicated()) {
            indexingWorker.indexAsync(created.id());
        }
        return created;
    }

    @Transactional
    public DocQaDtos.DocumentResponse updateDocument(UUID documentId, String title, String sourceName,
                                                     String content, Integer expectedVersion) {
        DocumentEntity doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

        if (expectedVersion != null && doc.getVersion() != expectedVersion) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Version mismatch: expected " + expectedVersion + " but current version is " + doc.getVersion());
        }

        String normalizedContent = normalizeContent(content);
        String cleanTitle = title.trim();
        String effectiveSource = (sourceName == null || sourceName.isBlank()) ? cleanTitle : sourceName.trim();
        String newHash = sha256(cleanTitle + "\n" + normalizedContent);

        var conflict = documentRepository.findByContentHash(newHash);
        if (conflict.isPresent() && !conflict.get().getId().equals(documentId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another document already has identical title and content");
        }

        Instant now = Instant.now();
        chunkRepository.deleteByDocumentId(documentId);
        chunkRepository.flush();

        List<TextChunker.ChunkSlice> slices = chunker.split(normalizedContent);
        List<DocumentChunkEntity> entities = slices.stream()
                .map(s -> new DocumentChunkEntity(documentId, s.index(), s.startOffset(), s.endOffset(), s.content(), now))
                .toList();
        chunkRepository.saveAll(entities);

        doc.updateContent(cleanTitle, effectiveSource, normalizedContent, newHash, now);
        doc.markReady(entities.size(), now);
        DocumentEntity saved = documentRepository.saveAndFlush(doc);

        return toDocResponse(saved, false);
    }

    @Transactional
    public DocQaDtos.DocumentResponse reindexDocument(UUID documentId) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId);
        }
        indexingWorker.indexSynchronously(documentId);
        DocumentEntity updated = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));
        return toDocResponse(updated, false);
    }

    @Transactional
    public DocQaDtos.ReindexSummaryResponse reindexAll() {
        List<DocumentEntity> all = documentRepository.findAll();
        int totalChunks = 0;
        for (DocumentEntity doc : all) {
            indexingWorker.indexSynchronously(doc.getId());
            DocumentEntity refreshed = documentRepository.findById(doc.getId()).orElse(doc);
            totalChunks += refreshed.getChunkCount();
        }
        return new DocQaDtos.ReindexSummaryResponse(all.size(), totalChunks);
    }

    @Transactional(readOnly = true)
    public Page<DocQaDtos.DocumentResponse> listDocuments(DocumentStatus status, int page, int size) {
        validatePagination(page, size);
        PageRequest pr = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<DocumentEntity> result = status != null
                ? documentRepository.findByStatus(status, pr)
                : documentRepository.findAll(pr);
        return result.map(d -> toDocResponse(d, false));
    }

    @Transactional(readOnly = true)
    public DocQaDtos.DocumentDetailResponse getDocument(UUID documentId) {
        DocumentEntity doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));
        List<DocQaDtos.ChunkView> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId).stream()
                .map(c -> new DocQaDtos.ChunkView(c.getId(), c.getChunkIndex(), c.getStartOffset(), c.getEndOffset(), c.getContent()))
                .toList();
        return new DocQaDtos.DocumentDetailResponse(toDocResponse(doc, false), chunks);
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
    public List<DocQaDtos.CitationResponse> search(String query, Integer topKOverride, Double minScoreOverride, String strategyOverride) {
        ChunkRetriever retriever = resolveRetriever(strategyOverride);
        int topK = topKOverride != null ? topKOverride : defaultTopK;
        double minScore = minScoreOverride != null ? minScoreOverride : defaultMinScoreFor(retriever.strategyName());
        return toCitations(retrieve(query, retriever, topK, minScore));
    }

    @Transactional
    public DocQaDtos.AskResponse ask(String question, Integer topKOverride, Double minScoreOverride, String strategyOverride) {
        long startNanos = System.nanoTime();
        ChunkRetriever retriever = resolveRetriever(strategyOverride);
        int topK = topKOverride != null ? topKOverride : defaultTopK;
        double minScore = minScoreOverride != null ? minScoreOverride : defaultMinScoreFor(retriever.strategyName());

        List<TfIdfSimilarityEngine.ScoredChunk> hits = retrieve(question, retriever, topK, minScore);
        double topScore = hits.isEmpty() ? 0.0 : hits.get(0).score();

        boolean answered;
        String answer;
        String refusalReason;
        String provider;
        boolean fallbackUsed;
        List<DocQaDtos.CitationResponse> citations;

        if (hits.isEmpty()) {
            answered = false;
            answer = null;
            refusalReason = "Insufficient evidence in indexed documents to answer this question.";
            provider = "retrieval-gate";
            fallbackUsed = false;
            citations = List.of();
        } else {
            AnswerGenerator.GenerationResult generated = answerGenerator.generate(question, hits);
            answered = generated.answered();
            answer = generated.answered() ? generated.answer() : null;
            refusalReason = generated.answered() ? null : generated.refusalReason();
            provider = generated.providerName();
            fallbackUsed = generated.fallbackUsed();
            citations = generated.answered() ? toCitations(hits) : List.of();
        }

        long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        UUID historyId = UUID.randomUUID();
        historyRepository.save(new QaHistoryEntity(
                historyId, question, answered, answer, refusalReason, provider,
                retriever.strategyName(), fallbackUsed, topScore, latencyMs, Instant.now()
        ));

        if (!citations.isEmpty()) {
            List<QaHistoryCitationEntity> citationEntities = citations.stream()
                    .map(c -> new QaHistoryCitationEntity(
                            historyId, c.citationNumber(), c.documentId(), c.documentTitle(),
                            c.sourceName(), c.chunkIndex(), c.score(), c.excerpt()))
                    .toList();
            historyCitationRepository.saveAll(citationEntities);
        }

        return new DocQaDtos.AskResponse(
                historyId, question, answered, answer, refusalReason, provider,
                retriever.strategyName(), fallbackUsed, latencyMs, citations
        );
    }

    @Transactional(readOnly = true)
    public Page<DocQaDtos.QaHistoryResponse> listHistory(Boolean answeredFilter, int page, int size) {
        validatePagination(page, size);
        PageRequest pr = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<QaHistoryEntity> historyPage = answeredFilter != null
                ? historyRepository.findByAnswered(answeredFilter, pr)
                : historyRepository.findAll(pr);

        List<UUID> ids = historyPage.getContent().stream().map(QaHistoryEntity::getId).toList();
        Map<UUID, List<QaHistoryCitationEntity>> citationsByHistory = ids.isEmpty()
                ? Map.of()
                : historyCitationRepository.findByHistoryIdInOrderByCitationNumberAsc(ids).stream()
                .collect(Collectors.groupingBy(QaHistoryCitationEntity::getHistoryId));

        return historyPage.map(h -> toHistoryResponse(h, citationsByHistory.getOrDefault(h.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public DocQaDtos.QaHistoryResponse getHistoryEntry(UUID historyId) {
        QaHistoryEntity h = historyRepository.findById(historyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "History entry not found: " + historyId));
        List<QaHistoryCitationEntity> citations = historyCitationRepository.findByHistoryIdOrderByCitationNumberAsc(historyId);
        return toHistoryResponse(h, citations);
    }

    private List<TfIdfSimilarityEngine.ScoredChunk> retrieve(String query, ChunkRetriever retriever, int topK, double minScore) {
        List<DocumentEntity> readyDocs = documentRepository.findByStatus(DocumentStatus.READY);
        if (readyDocs.isEmpty()) {
            return List.of();
        }
        Map<UUID, DocumentEntity> docsById = readyDocs.stream()
                .collect(Collectors.toMap(DocumentEntity::getId, Function.identity()));
        List<DocumentChunkEntity> readyChunks = chunkRepository.findByDocumentIdIn(docsById.keySet());
        if (readyChunks.isEmpty()) {
            return List.of();
        }
        return retriever.search(query, readyChunks, docsById, topK, minScore);
    }

    private ChunkRetriever resolveRetriever(String strategyOverride) {
        String key = (strategyOverride == null || strategyOverride.isBlank())
                ? defaultStrategy
                : strategyOverride.trim().toLowerCase(Locale.ROOT);
        ChunkRetriever retriever = retrieversByName.get(key);
        if (retriever == null) {
            throw new IllegalArgumentException("Unsupported retrieval strategy: '" + key + "'. Allowed: " + retrieversByName.keySet());
        }
        return retriever;
    }

    private double defaultMinScoreFor(String strategy) {
        return "tfidf".equals(strategy) ? minScoreTfIdf : minScoreHybrid;
    }

    private String normalizeContent(String content) {
        String normalized = content.replace("\r\n", "\n").trim();
        if (normalized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Document content cannot be blank");
        }
        return normalized;
    }

    private void validatePagination(int page, int size) {
        if (page < 0 || page > 1000) {
            throw new IllegalArgumentException("page must be between 0 and 1000");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
    }

    private List<DocQaDtos.CitationResponse> toCitations(List<TfIdfSimilarityEngine.ScoredChunk> hits) {
        List<DocQaDtos.CitationResponse> citations = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            TfIdfSimilarityEngine.ScoredChunk h = hits.get(i);
            citations.add(new DocQaDtos.CitationResponse(
                    i + 1, h.documentId(), h.documentTitle(), h.sourceName(), h.chunkIndex(), h.score(), h.content()));
        }
        return citations;
    }

    private DocQaDtos.DocumentResponse toDocResponse(DocumentEntity d, boolean deduplicated) {
        return new DocQaDtos.DocumentResponse(
                d.getId(), d.getTitle(), d.getSourceName(), d.getStatus(), d.getVersion(),
                d.getCharCount(), d.getChunkCount(), deduplicated, d.getErrorMessage(),
                d.getCreatedAt(), d.getUpdatedAt(), d.getIndexedAt());
    }

    private DocQaDtos.QaHistoryResponse toHistoryResponse(QaHistoryEntity h, List<QaHistoryCitationEntity> citations) {
        List<DocQaDtos.CitationResponse> citationViews = citations.stream()
                .map(c -> new DocQaDtos.CitationResponse(
                        c.getCitationNumber(), c.getDocumentId(), c.getDocumentTitle(),
                        c.getSourceName(), c.getChunkIndex(), c.getScore(), c.getExcerpt()))
                .toList();
        return new DocQaDtos.QaHistoryResponse(
                h.getId(), h.getQuestion(), h.isAnswered(), h.getAnswer(), h.getRefusalReason(),
                h.getProvider(), h.getRetrievalStrategy(), h.isFallbackUsed(),
                h.getTopScore(), h.getLatencyMs(), h.getCreatedAt(), citationViews);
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
