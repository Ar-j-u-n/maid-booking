package com.example.maidbooking.domain.support;

/** Where a report is: waiting for the support team, settled (money moved or a repeat visit given), or turned down. */
public enum CaseStatus {
    OPEN,
    RESOLVED,
    REJECTED
}
