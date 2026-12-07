package com.company.erp.warehouse;

/**
 * PENDING: recorded by the operator, waiting for the admin - stock has NOT moved.
 * APPROVED: the admin accepted it. A receipt has now added its stock; a give-out still moves no stock until it is settled into sales.
 * REJECTED: discarded - stock never moved and never will.
 */
public enum WarehouseEntryStatus {
    PENDING,
    APPROVED,
    REJECTED
}
