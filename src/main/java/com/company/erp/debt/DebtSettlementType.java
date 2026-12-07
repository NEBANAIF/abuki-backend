package com.company.erp.debt;

/** How one step of a credit was settled. */
public enum DebtSettlementType {
    /** Cash / bank payment. */
    MONEY,
    /** Gave the supplier units of a product the credit was for (valued at what it was bought for). */
    EXCHANGE_SAME,
    /** Gave the supplier units of another product (valued at an agreed price). */
    EXCHANGE_DIFFERENT
}
