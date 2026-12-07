package com.company.erp.returns.customer;

/** How the customer is made whole for returned goods. */
public enum CustomerReturnSettlementType {
    /** Money back. */
    MONEY_REFUND,
    /** The same product is given again. */
    EXCHANGE_SAME,
    /** Another product is given instead. */
    EXCHANGE_DIFFERENT
}
