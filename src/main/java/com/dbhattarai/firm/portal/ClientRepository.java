package com.dbhattarai.firm.portal;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data repository for {@link Client} entities.
 */
public interface ClientRepository extends JpaRepository<Client, Long> {

    List<Client> findAllByOrderByNameAsc();

    Optional<Client> findByPan(String pan);

    Optional<Client> findByGstin(String gstin);
}
