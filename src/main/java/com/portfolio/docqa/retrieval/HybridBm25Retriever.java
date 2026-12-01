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

/**
 * Improved hybrid retriever combining:
 * 1. BM25 (k1=1.5, b=0.75) over lightly stemmed tokens with title weighting.
 * 2. Character 4-gram cosine similarity to tolerate morphological variants and minor typos.
 * 3. IDF-weighted query-term coverage to distinguish on-topic matches from plausible
 *    out-of-scope queries that share only a single generic domain word.
 */
@Component
public class HybridBm25Retriever implements ChunkRetriever {

    private static final double K1 = 1.5;
    private static final double B = 0.75;
    private static final double TITLE_WEIGHT = 1.5;

    @Override
    public String strategyName() {
        return "hybrid";
    }

    @Override
    public List<TfIdfSimilarityEngine.ScoredChunk> search(String query,
                                                          List<DocumentChunkEntity> chunks,
                                                          Map<UUID, DocumentEntity> documentsById,
                                                          int topK,
                                                          double minScore) {
        List<String> rawQueryTokens = TextTokenizer.tokenize(query);
        List<String> queryStems = LightStemmer.stemAll(rawQueryTokens);
        if (queryStems.isEmpty() || chunks.isEmpty()) {
            return List.of();
        }

        int n = chunks.size();
        List<Map<String, Double>> docTermFreqs = new ArrayList<>(n);
        List<Double> docLengths = new ArrayList<>(n);
        List<Map<String, Integer>> docNgrams = new ArrayList<>(n);
        Map<String, Integer> docFreq = new HashMap<>();

        double totalLength = 0.0;
        for (DocumentChunkEntity chunk : chunks) {
            DocumentEntity doc = documentsById.get(chunk.getDocumentId());
            List<String> bodyStems = LightStemmer.stemAll(TextTokenizer.tokenize(chunk.getContent()));
            List<String> titleStems = doc != null
                    ? LightStemmer.stemAll(TextTokenizer.tokenize(doc.getTitle()))
                    : List.of();

            Map<String, Double> tf = new HashMap<>();
            for (String s : bodyStems) {
                tf.merge(s, 1.0, Double::sum);
            }
            for (String s : titleStems) {
                tf.merge(s, TITLE_WEIGHT, Double::sum);
            }
            double len = bodyStems.size() + titleStems.size() * TITLE_WEIGHT;
            docTermFreqs.add(tf);
            docLengths.add(len);
            totalLength += len;

            for (String term : tf.keySet()) {
                docFreq.merge(term, 1, Integer::sum);
            }

            String combined = (doc != null ? doc.getTitle() + " " : "") + chunk.getContent();
            docNgrams.add(charNgrams(combined, 4));
        }

        double avgDocLen = totalLength / Math.max(1, n);
        Set<String> uniqueQueryTerms = new HashSet<>(queryStems);
        Map<String, Integer> queryNgrams = charNgrams(query, 4);

        // Compute query-side IDF sum and theoretical upper bound for BM25 normalization
        Map<String, Double> idfMap = new HashMap<>();
        double totalQueryIdf = 0.0;
        double maxPossibleBm25 = 0.0;
        for (String term : uniqueQueryTerms) {
            int df = docFreq.getOrDefault(term, 0);
            double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
            idfMap.put(term, idf);
            totalQueryIdf += idf;
            maxPossibleBm25 += idf * (K1 + 1.0);
        }

        List<TfIdfSimilarityEngine.ScoredChunk> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Double> tf = docTermFreqs.get(i);
            double dl = docLengths.get(i);

            double bm25 = 0.0;
            double matchedIdf = 0.0;
            int matchedTerms = 0;

            for (String term : uniqueQueryTerms) {
                Double freq = tf.get(term);
                if (freq != null && freq > 0.0) {
                    double idf = idfMap.get(term);
                    double denom = freq + K1 * (1.0 - B + B * (dl / Math.max(1.0, avgDocLen)));
                    bm25 += idf * ((freq * (K1 + 1.0)) / denom);
                    matchedIdf += idf;
                    matchedTerms++;
                }
            }

            double bm25Norm = maxPossibleBm25 > 0.0 ? Math.min(1.0, bm25 / maxPossibleBm25) : 0.0;
            double idfCoverage = totalQueryIdf > 0.0 ? matchedIdf / totalQueryIdf : 0.0;
            double ngramCos = cosineInt(queryNgrams, docNgrams.get(i));

            // Penalize single-word coincidence on multi-term queries to reduce false positives on plausible OOS queries
            double coverageGate = (uniqueQueryTerms.size() >= 3 && matchedTerms <= 1) ? 0.45 : 1.0;
            double combinedScore = coverageGate * (0.50 * bm25Norm + 0.30 * idfCoverage + 0.20 * ngramCos);

            if (combinedScore >= minScore) {
                DocumentChunkEntity chunk = chunks.get(i);
                DocumentEntity doc = documentsById.get(chunk.getDocumentId());
                results.add(new TfIdfSimilarityEngine.ScoredChunk(
                        chunk.getDocumentId(),
                        doc != null ? doc.getTitle() : "Unknown",
                        doc != null ? doc.getSourceName() : "unknown",
                        chunk.getChunkIndex(),
                        Math.round(combinedScore * 10000.0) / 10000.0,
                        chunk.getContent()
                ));
            }
        }

        results.sort(Comparator.comparingDouble(TfIdfSimilarityEngine.ScoredChunk::score).reversed()
                .thenComparingInt(TfIdfSimilarityEngine.ScoredChunk::chunkIndex));
        return results.size() <= topK ? results : results.subList(0, topK);
    }

    private Map<String, Integer> charNgrams(String text, int n) {
        List<String> tokens = TextTokenizer.tokenize(text);
        Map<String, Integer> counts = new HashMap<>();
        for (String tok : tokens) {
            if (tok.length() < n) {
                counts.merge(tok, 1, Integer::sum);
            } else {
                for (int i = 0; i <= tok.length() - n; i++) {
                    counts.merge(tok.substring(i, i + n), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    private double cosineInt(Map<String, Integer> a, Map<String, Integer> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int v : a.values()) normA += (double) v * v;
        for (int v : b.values()) normB += (double) v * v;
        if (normA == 0.0 || normB == 0.0) return 0.0;
        for (Map.Entry<String, Integer> e : a.entrySet()) {
            Integer bv = b.get(e.getKey());
            if (bv != null) {
                dot += (double) e.getValue() * bv;
            }
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
