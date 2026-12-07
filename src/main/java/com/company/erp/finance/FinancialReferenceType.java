package com.company.erp.finance;

/**
 * What kind of business document caused a financial transaction - mirrors
 * StockReferenceType's role for StockHistory. Paired with a referenceId
 * (UUID) on FinancialTransaction to deep-link back to the source document.
 */
public enum FinancialReferenceType {
    SALE,
    EXPENSE,
    LOAN_PAYMENT,
    CUSTOMER_RETURN,
    SALE_VOID,
    /** A repayment / exchange step of a credit the business owes (My Credits & Loans). */
    DEBT_PAYMENT,
    /** A loan settled with products (money paid back to the borrower for the difference). */
    LOAN_SETTLEMENT
}
