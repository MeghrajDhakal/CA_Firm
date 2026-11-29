package com.dbhattarai.firm.publicsite.repository;

import com.dbhattarai.firm.publicsite.entity.ComplianceRule;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for statutory compliance rules.
 */
public interface ComplianceRuleRepository extends JpaRepository<ComplianceRule, String> {

    List<ComplianceRule> findAllByOrderBySortOrderAscIdAsc();
}
