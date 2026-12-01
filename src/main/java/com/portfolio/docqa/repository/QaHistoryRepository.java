package com.portfolio.docqa.repository;

import com.portfolio.docqa.domain.QaHistoryEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface QaHistoryRepository extends JpaRepository<QaHistoryEntity, UUID> {
    Page<QaHistoryEntity> findByAnswered(boolean answered, Pageable pageable);
}
