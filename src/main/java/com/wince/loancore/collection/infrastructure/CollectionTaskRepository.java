package com.wince.loancore.collection.infrastructure;

import com.wince.loancore.collection.domain.CollectionTask;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Tâches de recouvrement (L7). */
@Repository
public interface CollectionTaskRepository extends JpaRepository<CollectionTask, UUID> {

    Optional<CollectionTask> findFirstByLoanIdAndStatusNotOrderByCreatedAtAsc(
            UUID loanId, CollectionTask.Status status);

    List<CollectionTask> findByLoanIdOrderByCreatedAtAsc(UUID loanId);

    List<CollectionTask> findByAssignedToOrderByCreatedAtAsc(UUID assignedTo);

    List<CollectionTask> findByStatusNotOrderByCreatedAtAsc(CollectionTask.Status status);

    long countByAssignedToAndStatusNot(UUID assignedTo, CollectionTask.Status status);
}
