package com.portfolio.docqa.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "documents")
public class DocumentEntity {

    @Id
    private UUID id;

    @Column(name = "title", nullable = false, length = 180)
    private String title;

    @Column(name = "source_name", nullable = false, length = 180)
    private String sourceName;

    @Column(name = "content_hash", nullable = false, unique = true, length = 64)
    private String contentHash;

    @Column(name = "char_count", nullable = false)
    private int charCount;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private DocumentStatus status;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "raw_content", nullable = false, columnDefinition = "TEXT")
    private String rawContent;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "indexed_at")
    private Instant indexedAt;

    protected DocumentEntity() {
    }

    public DocumentEntity(UUID id, String title, String sourceName, String contentHash,
                          String rawContent, DocumentStatus status, int chunkCount, Instant now) {
        Instant truncated = now.truncatedTo(ChronoUnit.MILLIS);
        this.id = id;
        this.title = title;
        this.sourceName = sourceName;
        this.contentHash = contentHash;
        this.rawContent = rawContent;
        this.charCount = rawContent.length();
        this.chunkCount = chunkCount;
        this.status = status;
        this.version = 1;
        this.createdAt = truncated;
        this.updatedAt = truncated;
        this.indexedAt = status == DocumentStatus.READY ? truncated : null;
    }

    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public String getSourceName() { return sourceName; }
    public String getContentHash() { return contentHash; }
    public int getCharCount() { return charCount; }
    public int getChunkCount() { return chunkCount; }
    public DocumentStatus getStatus() { return status; }
    public int getVersion() { return version; }
    public String getRawContent() { return rawContent; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getIndexedAt() { return indexedAt; }

    public void markProcessing(Instant now) {
        this.status = DocumentStatus.PROCESSING;
        this.errorMessage = null;
        this.updatedAt = now.truncatedTo(ChronoUnit.MILLIS);
    }

    public void markReady(int chunkCount, Instant now) {
        Instant truncated = now.truncatedTo(ChronoUnit.MILLIS);
        this.status = DocumentStatus.READY;
        this.chunkCount = chunkCount;
        this.errorMessage = null;
        this.indexedAt = truncated;
        this.updatedAt = truncated;
    }

    public void markFailed(String error, Instant now) {
        this.status = DocumentStatus.FAILED;
        this.errorMessage = error != null && error.length() > 500 ? error.substring(0, 500) : error;
        this.updatedAt = now.truncatedTo(ChronoUnit.MILLIS);
    }

    public void updateContent(String title, String sourceName, String rawContent, String contentHash, Instant now) {
        Instant truncated = now.truncatedTo(ChronoUnit.MILLIS);
        this.title = title;
        this.sourceName = sourceName;
        this.rawContent = rawContent;
        this.charCount = rawContent.length();
        this.contentHash = contentHash;
        this.version++;
        this.updatedAt = truncated;
    }
}
