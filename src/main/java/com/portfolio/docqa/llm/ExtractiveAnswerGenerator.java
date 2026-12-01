package com.portfolio.docqa.llm;

import com.portfolio.docqa.retrieval.TextTokenizer;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "extractive", matchIfMissing = true)
public class ExtractiveAnswerGenerator implements AnswerGenerator {

    @Override
    public GenerationResult generate(String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return new GenerationResult(
                    false,
                    null,
                    "No supporting passages met the minimum similarity threshold.",
                    "extractive-local"
            );
        }

        Set<String> queryTerms = new HashSet<>(TextTokenizer.tokenize(question));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < evidence.size(); i++) {
            TfIdfSimilarityEngine.ScoredChunk chunk = evidence.get(i);
            String bestSentence = pickBestSentence(chunk.content(), queryTerms);
            if (i > 0) {
                sb.append(" ");
            }
            sb.append(bestSentence).append(" [").append(i + 1).append("]");
        }
        return new GenerationResult(true, sb.toString(), null, "extractive-local");
    }

    private String pickBestSentence(String text, Set<String> queryTerms) {
        String[] sentences = text.split("(?<=[.!?])\\s+");
        String best = sentences[0].trim();
        int bestHits = -1;
        for (String s : sentences) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) continue;
            int hits = 0;
            for (String tok : TextTokenizer.tokenize(trimmed)) {
                if (queryTerms.contains(tok)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                best = trimmed;
            }
        }
        return best;
    }
}
