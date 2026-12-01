package com.portfolio.docqa.repository;

import com.portfolio.docqa.domain.DocumentChunkEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DocumentChunkRepository extends JpaRepository<DocumentChunkEntity, UUID> {
    List<DocumentChunkEntity> findByDocumentIdOrderByChunkIndexAsc(UUID documentId);
    List<DocumentChunkEntity> findByDocumentIdIn(Collection<UUID> documentIds);
    void deleteByDocumentId(UUID documentId);
}
