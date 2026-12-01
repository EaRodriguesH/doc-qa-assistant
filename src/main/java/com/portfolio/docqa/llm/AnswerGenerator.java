package com.portfolio.docqa.llm;

import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;

import java.util.List;

public interface AnswerGenerator {

    record GenerationResult(
            boolean answered,
            String answer,
            String refusalReason,
            String providerName,
            boolean fallbackUsed
    ) {
        public GenerationResult(boolean answered, String answer, String refusalReason, String providerName) {
            this(answered, answer, refusalReason, providerName, false);
        }
    }

    GenerationResult generate(String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence);
}
