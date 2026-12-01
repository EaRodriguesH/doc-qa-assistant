package com.portfolio.docqa.retrieval;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import com.portfolio.docqa.domain.DocumentEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ChunkRetriever {

    String strategyName();

    List<TfIdfSimilarityEngine.ScoredChunk> search(String query,
                                                   List<DocumentChunkEntity> chunks,
                                                   Map<UUID, DocumentEntity> documentsById,
                                                   int topK,
                                                   double minScore);
}
