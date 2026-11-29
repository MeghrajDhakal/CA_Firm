package com.dbhattarai.firm.publicsite.repository;

import com.dbhattarai.firm.publicsite.entity.QuickCallback;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for quick callback requests.
 */
public interface QuickCallbackRepository extends JpaRepository<QuickCallback, String> {

    List<QuickCallback> findTop10ByOrderByCreatedAtDesc();
}
