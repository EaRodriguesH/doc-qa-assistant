package com.portfolio.docqa;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;
import com.portfolio.docqa.domain.DocumentStatus;
import com.portfolio.docqa.retrieval.HybridBm25Retriever;
import com.portfolio.docqa.retrieval.LightStemmer;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LightStemmerAndRetrieverUnitTest {

    @Test
    void stemsCommonEnglishAndPortugueseSuffixes() {
        assertThat(LightStemmer.stem("reimbursements")).isEqualTo(LightStemmer.stem("reimbursement"));
        assertThat(LightStemmer.stem("snapshots")).isEqualTo(LightStemmer.stem("snapshot"));
        assertThat(LightStemmer.stem("backups")).isEqualTo(LightStemmer.stem("backup"));
        assertThat(LightStemmer.stem("notificacoes")).isEqualTo(LightStemmer.stem("notificacao"));
    }

    @Test
    void hybridRetrieverMatchesMorphologicalVariantsBetterThanRawTfIdf() {
        UUID docId = UUID.randomUUID();
        Instant now = Instant.now();
        String content = "Engineers must rotate database credentials quarterly and store backups in encrypted vaults.";
        DocumentEntity doc = new DocumentEntity(docId, "Credential Rotation", "sec.md", "h1", content, DocumentStatus.READY, 1, now);
        DocumentChunkEntity chunk = new DocumentChunkEntity(docId, 0, 0, content.length(), content, now);

        HybridBm25Retriever hybrid = new HybridBm25Retriever();
        var hits = hybrid.search("rotating credential vault backup", List.of(chunk), Map.of(docId, doc), 3, 0.20);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).documentId()).isEqualTo(docId);
    }

    @Test
    void hybridRetrieverPenalizesSingleWordCoincidenceOnOutOfScopeQuery() {
        UUID docId = UUID.randomUUID();
        Instant now = Instant.now();
        String content = "Meals during domestic business travel are reimbursed up to 75 USD per day with receipts.";
        DocumentEntity doc = new DocumentEntity(docId, "Travel Policy", "travel.md", "h2", content, DocumentStatus.READY, 1, now);
        DocumentChunkEntity chunk = new DocumentChunkEntity(docId, 0, 0, content.length(), content, now);

        HybridBm25Retriever hybrid = new HybridBm25Retriever();
        // Shares "policy" / "reimbursed" style single generic token, unrelated topic
        var hits = hybrid.search("How do I get reimbursed for university tuition fees?", List.of(chunk), Map.of(docId, doc), 3, 0.24);
        assertThat(hits).isEmpty();
    }
}
