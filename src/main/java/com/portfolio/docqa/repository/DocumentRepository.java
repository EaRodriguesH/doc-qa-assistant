package com.portfolio.docqa.repository;

import com.portfolio.docqa.domain.DocumentEntity;
import com.portfolio.docqa.domain.DocumentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {
    Optional<DocumentEntity> findByContentHash(String contentHash);
    Page<DocumentEntity> findByStatus(DocumentStatus status, Pageable pageable);
    List<DocumentEntity> findByStatus(DocumentStatus status);
}
