package com.company.erp.stockhistory;

public enum StockMovementType {
    PURCHASE,
    SALE,
    TRANSFER_OUT,
    TRANSFER_IN,
    CUSTOMER_RETURN,
    SUPPLIER_RETURN,
    ADJUSTMENT,
    DAMAGED,
    LOST,
    SALE_VOID,
    /** Stock added directly as a new batch (Batches > Add Batch), not via a purchase order. */
    BATCH_ADDED,
    /** The warehouse operator received stock (quantity only; the cost is filled in later by a manager). */
    WAREHOUSE_RECEIPT,
    /** The warehouse operator gave stock out; the admin later turns it into sales. */
    WAREHOUSE_ISSUE,
    /** Products given to a supplier to settle (part of) a credit owed to them (My Credits & Loans). */
    SUPPLIER_SETTLEMENT,
    /** Products given to a customer in exchange for returned goods (settling a refund obligation). */
    CUSTOMER_EXCHANGE,
    /** Products received from a borrower instead of money (settling a loan). */
    LOAN_SETTLEMENT_IN
}
