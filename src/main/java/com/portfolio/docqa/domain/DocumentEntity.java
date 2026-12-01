package com.portfolio.docqa.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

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

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected DocumentEntity() {
    }

    public DocumentEntity(UUID id, String title, String sourceName, String contentHash,
                          int charCount, int chunkCount, Instant now) {
        this.id = id;
        this.title = title;
        this.sourceName = sourceName;
        this.contentHash = contentHash;
        this.charCount = charCount;
        this.chunkCount = chunkCount;
        this.createdAt = now.truncatedTo(ChronoUnit.MILLIS);
    }

    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public String getSourceName() { return sourceName; }
    public String getContentHash() { return contentHash; }
    public int getCharCount() { return charCount; }
    public int getChunkCount() { return chunkCount; }
    public Instant getCreatedAt() { return createdAt; }
}
