package com.portfolio.docqa.web;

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
            @NotBlank @Size(max = 180) String title,
            @Size(max = 180) String sourceName,
            @NotBlank @Size(max = 100_000) String content
    ) {
    }

    public record DocumentResponse(
            UUID id,
            String title,
            String sourceName,
            int charCount,
            int chunkCount,
            Instant createdAt
    ) {
    }

    public record SearchRequest(
            @NotBlank @Size(max = 500) String query,
            @Min(1) @Max(10) Integer topK,
            Double minScore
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
            @NotBlank @Size(max = 500) String question,
            @Min(1) @Max(10) Integer topK,
            Double minScore
    ) {
    }

    public record AskResponse(
            String question,
            boolean answered,
            String answer,
            String refusalReason,
            String provider,
            List<CitationResponse> citations
    ) {
    }
}
