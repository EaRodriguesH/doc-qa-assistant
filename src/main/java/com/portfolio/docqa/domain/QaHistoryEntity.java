package com.portfolio.docqa.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "qa_history")
public class QaHistoryEntity {

    @Id
    private UUID id;

    @Column(name = "question", nullable = false, length = 500)
    private String question;

    @Column(name = "answered", nullable = false)
    private boolean answered;

    @Column(name = "answer", columnDefinition = "TEXT")
    private String answer;

    @Column(name = "refusal_reason", length = 500)
    private String refusalReason;

    @Column(name = "provider", nullable = false, length = 80)
    private String provider;

    @Column(name = "retrieval_strategy", nullable = false, length = 32)
    private String retrievalStrategy;

    @Column(name = "fallback_used", nullable = false)
    private boolean fallbackUsed;

    @Column(name = "top_score", nullable = false)
    private double topScore;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected QaHistoryEntity() {
    }

    public QaHistoryEntity(UUID id, String question, boolean answered, String answer,
                           String refusalReason, String provider, String retrievalStrategy,
                           boolean fallbackUsed, double topScore, long latencyMs, Instant now) {
        this.id = id;
        this.question = question;
        this.answered = answered;
        this.answer = answer;
        this.refusalReason = refusalReason;
        this.provider = provider;
        this.retrievalStrategy = retrievalStrategy;
        this.fallbackUsed = fallbackUsed;
        this.topScore = topScore;
        this.latencyMs = latencyMs;
        this.createdAt = now.truncatedTo(ChronoUnit.MILLIS);
    }

    public UUID getId() { return id; }
    public String getQuestion() { return question; }
    public boolean isAnswered() { return answered; }
    public String getAnswer() { return answer; }
    public String getRefusalReason() { return refusalReason; }
    public String getProvider() { return provider; }
    public String getRetrievalStrategy() { return retrievalStrategy; }
    public boolean isFallbackUsed() { return fallbackUsed; }
    public double getTopScore() { return topScore; }
    public long getLatencyMs() { return latencyMs; }
    public Instant getCreatedAt() { return createdAt; }
}
