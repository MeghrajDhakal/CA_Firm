package com.dbhattarai.firm.billing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data repository for {@link Invoice} entities with eager association loading.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    @EntityGraph(attributePaths = {"client", "task", "createdBy"})
    List<Invoice> findAllByOrderByCreatedAtDescIdDesc();

    @EntityGraph(attributePaths = {"client", "task", "createdBy"})
    List<Invoice> findByClientIdOrderByCreatedAtDescIdDesc(Long clientId);

    @EntityGraph(attributePaths = {"client", "task", "createdBy"})
    Optional<Invoice> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"client", "task", "createdBy"})
    Optional<Invoice> findByInvoiceNumber(String invoiceNumber);

    boolean existsByInvoiceNumber(String invoiceNumber);
}
