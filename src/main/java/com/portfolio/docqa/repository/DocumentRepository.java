package com.portfolio.docqa.repository;

import com.portfolio.docqa.domain.DocumentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {
    Optional<DocumentEntity> findByContentHash(String contentHash);
}
