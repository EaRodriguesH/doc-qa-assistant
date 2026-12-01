package com.portfolio.docqa.retrieval;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class TfIdfSimilarityEngine implements ChunkRetriever {

    @Override
    public String strategyName() {
        return "tfidf";
    }

    public record ScoredChunk(
            UUID documentId,
            String documentTitle,
            String sourceName,
            int chunkIndex,
            double score,
            String content
    ) {
    }

    public List<ScoredChunk> search(String query,
                                    List<DocumentChunkEntity> chunks,
                                    Map<UUID, DocumentEntity> documentsById,
                                    int topK,
                                    double minScore) {
        List<String> queryTokens = TextTokenizer.tokenize(query);
        if (queryTokens.isEmpty() || chunks.isEmpty()) {
            return List.of();
        }

        int n = chunks.size();
        List<List<String>> chunkTokensList = new ArrayList<>(n);
        Map<String, Integer> docFreq = new HashMap<>();

        for (DocumentChunkEntity chunk : chunks) {
            DocumentEntity doc = documentsById.get(chunk.getDocumentId());
            String enriched = (doc != null ? doc.getTitle() + " " : "") + chunk.getContent();
            List<String> tokens = TextTokenizer.tokenize(enriched);
            chunkTokensList.add(tokens);
            Set<String> unique = new HashSet<>(tokens);
            for (String term : unique) {
                docFreq.merge(term, 1, Integer::sum);
            }
        }

        Map<String, Double> queryVec = buildTfIdfVector(queryTokens, docFreq, n);
        double queryNorm = l2Norm(queryVec);
        if (queryNorm == 0.0) {
            return List.of();
        }

        List<ScoredChunk> scored = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Double> chunkVec = buildTfIdfVector(chunkTokensList.get(i), docFreq, n);
            double chunkNorm = l2Norm(chunkVec);
            if (chunkNorm == 0.0) {
                continue;
            }
            double dot = 0.0;
            for (Map.Entry<String, Double> q : queryVec.entrySet()) {
                Double cv = chunkVec.get(q.getKey());
                if (cv != null) {
                    dot += q.getValue() * cv;
                }
            }
            double cosine = dot / (queryNorm * chunkNorm);
            if (cosine >= minScore) {
                DocumentChunkEntity chunk = chunks.get(i);
                DocumentEntity doc = documentsById.get(chunk.getDocumentId());
                scored.add(new ScoredChunk(
                        chunk.getDocumentId(),
                        doc != null ? doc.getTitle() : "Unknown",
                        doc != null ? doc.getSourceName() : "unknown",
                        chunk.getChunkIndex(),
                        Math.round(cosine * 10000.0) / 10000.0,
                        chunk.getContent()
                ));
            }
        }

        scored.sort(Comparator.comparingDouble(ScoredChunk::score).reversed()
                .thenComparingInt(ScoredChunk::chunkIndex));
        return scored.size() <= topK ? scored : scored.subList(0, topK);
    }

    private Map<String, Double> buildTfIdfVector(List<String> tokens, Map<String, Integer> docFreq, int totalDocs) {
        Map<String, Integer> tf = new HashMap<>();
        for (String t : tokens) {
            tf.merge(t, 1, Integer::sum);
        }
        Map<String, Double> vec = new HashMap<>();
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            int df = docFreq.getOrDefault(e.getKey(), 0);
            if (df == 0) {
                continue;
            }
            double idf = Math.log((totalDocs + 1.0) / (df + 1.0)) + 1.0;
            double weight = (1.0 + Math.log(e.getValue())) * idf;
            vec.put(e.getKey(), weight);
        }
        return vec;
    }

    private double l2Norm(Map<String, Double> vec) {
        double sum = 0.0;
        for (double v : vec.values()) {
            sum += v * v;
        }
        return Math.sqrt(sum);
    }
}
