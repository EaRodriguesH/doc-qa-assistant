package com.portfolio.docqa.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "qa_history_citations")
public class QaHistoryCitationEntity {

    @Id
    private UUID id;

    @Column(name = "history_id", nullable = false)
    private UUID historyId;

    @Column(name = "citation_number", nullable = false)
    private int citationNumber;

    @Column(name = "document_id", nullable = false)
    private UUID documentId;

    @Column(name = "document_title", nullable = false, length = 180)
    private String documentTitle;

    @Column(name = "source_name", nullable = false, length = 180)
    private String sourceName;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(name = "score", nullable = false)
    private double score;

    @Column(name = "excerpt", nullable = false, columnDefinition = "TEXT")
    private String excerpt;

    protected QaHistoryCitationEntity() {
    }

    public QaHistoryCitationEntity(UUID historyId, int citationNumber, UUID documentId,
                                   String documentTitle, String sourceName, int chunkIndex,
                                   double score, String excerpt) {
        this.id = UUID.randomUUID();
        this.historyId = historyId;
        this.citationNumber = citationNumber;
        this.documentId = documentId;
        this.documentTitle = documentTitle;
        this.sourceName = sourceName;
        this.chunkIndex = chunkIndex;
        this.score = score;
        this.excerpt = excerpt;
    }

    public UUID getId() { return id; }
    public UUID getHistoryId() { return historyId; }
    public int getCitationNumber() { return citationNumber; }
    public UUID getDocumentId() { return documentId; }
    public String getDocumentTitle() { return documentTitle; }
    public String getSourceName() { return sourceName; }
    public int getChunkIndex() { return chunkIndex; }
    public double getScore() { return score; }
    public String getExcerpt() { return excerpt; }
}
