package com.portfolio.docqa.llm;

import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;

import java.util.List;

public interface AnswerGenerator {

    record GenerationResult(
            boolean answered,
            String answer,
            String refusalReason,
            String providerName
    ) {
    }

    GenerationResult generate(String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence);
}
