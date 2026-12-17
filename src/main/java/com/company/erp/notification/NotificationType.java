package com.company.erp.notification;

/** What kind of activity a notification reports. Stock changes carry their own wording (title/message). */
public enum NotificationType {
    SALE_COMPLETED,
    SALE_VOIDED,
    /** A sale entered with a past date that waits for an admin's approval (see sales.SaleDateService). */
    SALE_BACKDATED,
    STOCK_CHANGE
}
