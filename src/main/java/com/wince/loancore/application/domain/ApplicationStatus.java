package com.wince.loancore.application.domain;

/** Statuts de demande de crédit. */
public enum ApplicationStatus {
    DRAFT,
    SUBMITTED,
    SCORED,
    AUTO_REJECTED,
    UNDER_REVIEW,
    APPROVED,
    REJECTED,
    NEEDS_INFO,
    EXPIRED
}