package com.company.erp.debt;

/** What kind of money the business owes. */
public enum DebtType {
    BANK_LOAN,
    SUPPLIER_CREDIT,
    PERSONAL,
    OTHER,
    /** An obligation to a customer: a returned sale not yet refunded / exchanged. Created only by a customer return. */
    CUSTOMER_REFUND
}
