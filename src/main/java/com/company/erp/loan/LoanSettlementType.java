package com.company.erp.loan;

/** A loan settled with products (money is a normal loan payment). */
public enum LoanSettlementType {
    /** The borrower gave back the products it took. */
    RETURN_SAME,
    /** The borrower gave other products instead. */
    EXCHANGE_DIFFERENT
}
