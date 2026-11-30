package com.dbhattarai.firm.ai;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StatutoryKnowledgeRepository extends JpaRepository<StatutoryKnowledgeChunk, Long> {

    List<StatutoryKnowledgeChunk> findAllByOrderByIdAsc();
}
