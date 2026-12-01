package com.dbhattarai.firm.practice;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {

    List<NotificationOutbox> findByStatusOrderByCreatedAtAsc(String status);

    List<NotificationOutbox> findTop50ByOrderByCreatedAtDescIdDesc();

    long countByStatus(String status);
}
