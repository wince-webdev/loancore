package com.wince.loancore.notification.infrastructure;

import com.wince.loancore.notification.domain.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** File d'événements transactionnels en attente de relais (RG-NTF-01). */
@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByStatusOrderByCreatedAtAsc(OutboxEvent.Status status);

    long countByStatus(OutboxEvent.Status status);
}
