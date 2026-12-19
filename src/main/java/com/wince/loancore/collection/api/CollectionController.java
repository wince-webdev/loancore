package com.wince.loancore.collection.api;

import com.wince.loancore.collection.application.CollectionTaskService;
import com.wince.loancore.collection.domain.CollectionTask;
import com.wince.loancore.shared.api.Actor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tâches de recouvrement (matrice §6) : consultation et suivi par
 * CREDIT_MANAGER et COLLECTOR. Un COLLECTOR ne voit et ne modifie que ses
 * tâches (404 pour celles des autres, jamais 403).
 */
@RestController
@RequestMapping("/api/v1/collections/tasks")
@Tag(name = "Recouvrement", description = "Tâches, promesses de paiement, assignation")
public class CollectionController {

    private final CollectionTaskService tasks;

    public CollectionController(CollectionTaskService tasks) {
        this.tasks = tasks;
    }

    public record TaskView(UUID id, UUID loanId, UUID installmentId, UUID assignedTo,
                           int priority, String status, LocalDate promiseDate,
                           BigDecimal promiseAmount, String notes, Instant createdAt,
                           Instant updatedAt, Instant closedAt) {
        static TaskView from(CollectionTask t) {
            return new TaskView(t.getId(), t.getLoanId(), t.getInstallmentId(), t.getAssignedTo(),
                    t.getPriority(), t.getStatus().name(), t.getPromiseDate(), t.getPromiseAmount(),
                    t.getNotes(), t.getCreatedAt(), t.getUpdatedAt(), t.getClosedAt());
        }
    }

    public record TaskUpdateRequest(CollectionTask.Status status, LocalDate promiseDate,
                                    BigDecimal promiseAmount, String notes, UUID assignedTo) {
    }

    @Operation(summary = "Lister les tâches de recouvrement",
            description = "CREDIT_MANAGER : toutes ; COLLECTOR : les siennes")
    @GetMapping
    @PreAuthorize("hasAnyRole('CREDIT_MANAGER','COLLECTOR')")
    public List<TaskView> list(Authentication auth) {
        Actor actor = Actor.from(auth);
        return tasks.list(actor.id(), actor.role()).stream().map(TaskView::from).toList();
    }

    @Operation(summary = "Mettre à jour une tâche",
            description = "Statut, promesse de paiement, notes ; réassignation réservée au CREDIT_MANAGER")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('CREDIT_MANAGER','COLLECTOR')")
    public TaskView update(Authentication auth, @PathVariable UUID id,
                           @RequestBody TaskUpdateRequest request) {
        Actor actor = Actor.from(auth);
        return TaskView.from(tasks.update(actor.id(), actor.role(), id,
                new CollectionTaskService.TaskUpdate(request.status(), request.promiseDate(),
                        request.promiseAmount(), request.notes(), request.assignedTo())));
    }
}
