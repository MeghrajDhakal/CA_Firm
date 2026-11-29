package com.dbhattarai.firm.publicsite.repository;

import com.dbhattarai.firm.publicsite.entity.Consultation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for consultation booking records.
 */
public interface ConsultationRepository extends JpaRepository<Consultation, Long> {

    boolean existsByBookingId(String bookingId);

    List<Consultation> findTop10ByOrderByCreatedAtDesc();
}
