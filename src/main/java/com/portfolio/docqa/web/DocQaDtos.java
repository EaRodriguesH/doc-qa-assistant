package com.portfolio.docqa.web;

import com.portfolio.docqa.domain.DocumentStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DocQaDtos {

    private DocQaDtos() {
    }

    public record IngestDocumentRequest(
            @NotBlank @Size(max = 180) @NoControlChars String title,
            @Size(max = 180) @NoControlChars String sourceName,
            @NotBlank @Size(max = 100_000) @NoControlChars String content
    ) {
    }

    public record UpdateDocumentRequest(
            @NotBlank @Size(max = 180) @NoControlChars String title,
            @Size(max = 180) @NoControlChars String sourceName,
            @NotBlank @Size(max = 100_000) @NoControlChars String content
    ) {
    }

    public record DocumentResponse(
            UUID id,
            String title,
            String sourceName,
            DocumentStatus status,
            int version,
            int charCount,
            int chunkCount,
            boolean deduplicated,
            String errorMessage,
            Instant createdAt,
            Instant updatedAt,
            Instant indexedAt
    ) {
    }

    public record ChunkView(
            UUID id,
            int chunkIndex,
            int startOffset,
            int endOffset,
            String content
    ) {
    }

    public record DocumentDetailResponse(
            DocumentResponse document,
            List<ChunkView> chunks
    ) {
    }

    public record ReindexSummaryResponse(
            int reindexedDocuments,
            int totalChunks
    ) {
    }

    public record SearchRequest(
            @NotBlank @Size(max = 500) @NoControlChars String query,
            @Min(1) @Max(10) Integer topK,
            Double minScore,
            String strategy
    ) {
    }

    public record CitationResponse(
            int citationNumber,
            UUID documentId,
            String documentTitle,
            String sourceName,
            int chunkIndex,
            double score,
            String excerpt
    ) {
    }

    public record AskRequest(
            @NotBlank @Size(max = 500) @NoControlChars String question,
            @Min(1) @Max(10) Integer topK,
            Double minScore,
            String strategy
    ) {
    }

    public record AskResponse(
            UUID historyId,
            String question,
            boolean answered,
            String answer,
            String refusalReason,
            String provider,
            String retrievalStrategy,
            boolean fallbackUsed,
            long latencyMs,
            List<CitationResponse> citations
    ) {
    }

    public record QaHistoryResponse(
            UUID id,
            String question,
            boolean answered,
            String answer,
            String refusalReason,
            String provider,
            String retrievalStrategy,
            boolean fallbackUsed,
            double topScore,
            long latencyMs,
            Instant createdAt,
            List<CitationResponse> citations
    ) {
    }
}
