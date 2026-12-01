package com.portfolio.docqa.repository;

import com.portfolio.docqa.domain.QaHistoryCitationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface QaHistoryCitationRepository extends JpaRepository<QaHistoryCitationEntity, UUID> {
    List<QaHistoryCitationEntity> findByHistoryIdOrderByCitationNumberAsc(UUID historyId);
    List<QaHistoryCitationEntity> findByHistoryIdInOrderByCitationNumberAsc(Collection<UUID> historyIds);
}
