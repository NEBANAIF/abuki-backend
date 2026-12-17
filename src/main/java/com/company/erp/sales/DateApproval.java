package com.company.erp.sales;

/** A sale entered with a past date waits for an admin (PENDING) until it is APPROVED. Ordinary sales have none. */
public enum DateApproval {
    PENDING,
    APPROVED
}
