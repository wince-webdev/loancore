package com.wince.loancore.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Tâche de recouvrement (RG-COL-05, table V8) : créée à partir de J+1,
 * assignée à un COLLECTOR, éventuellement assortie d'une promesse de
 * paiement. Une seule tâche non terminée par prêt (index partiel).
 */
@Entity
@Table(name = "collection_task")
public class CollectionTask {

    public enum Status { OPEN, IN_PROGRESS, PROMISE_TO_PAY, DONE }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "installment_id")
    private UUID installmentId;

    @Column(name = "assigned_to")
    private UUID assignedTo;

    @Column(name = "priority", nullable = false)
    private int priority;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @Column(name = "promise_date")
    private LocalDate promiseDate;

    @Column(name = "promise_amount", precision = 19, scale = 4)
    private BigDecimal promiseAmount;

    @Column(name = "notes")
    private String notes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (status == null) {
            status = Status.OPEN;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }
    public UUID getInstallmentId() { return installmentId; }
    public void setInstallmentId(UUID installmentId) { this.installmentId = installmentId; }
    public UUID getAssignedTo() { return assignedTo; }
    public void setAssignedTo(UUID assignedTo) { this.assignedTo = assignedTo; }
    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public LocalDate getPromiseDate() { return promiseDate; }
    public void setPromiseDate(LocalDate promiseDate) { this.promiseDate = promiseDate; }
    public BigDecimal getPromiseAmount() { return promiseAmount; }
    public void setPromiseAmount(BigDecimal promiseAmount) { this.promiseAmount = promiseAmount; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }
}
