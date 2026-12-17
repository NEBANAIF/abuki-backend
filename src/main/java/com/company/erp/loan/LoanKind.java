package com.company.erp.loan;

/**
 * Where a loan came from. CREDIT_SALE and STORE_CREDIT are credit given to a customer (STORE_CREDIT is "give on credit" to a
 * neighbouring store). DEBT_EXCESS has no sale: products given to settle a credit were worth more than was owed and the
 * lender has not paid the difference back, so it owes us that much.
 */
public enum LoanKind {
    CREDIT_SALE,
    STORE_CREDIT,
    DEBT_EXCESS
}
