package com.company.erp.transfer;

/**
 * REQUESTED -> SHIPPED -> RECEIVED -> SENDER_CONFIRMED -> COMPLETED, or REJECTED / CANCELLED while still only REQUESTED.
 * COMPLETED is final: the transfer is locked and can never be changed or processed again.
 */
public enum TransferStatus {
    /** The receiving branch asked for stock. Nothing has moved. */
    REQUESTED,
    /** The sending branch shipped: the shipped quantity has left its stock. */
    SHIPPED,
    /** The receiving branch counted what arrived: that quantity was added to its stock; any difference is recorded. */
    RECEIVED,
    /** The sending branch reviewed the received quantity and discrepancy and confirmed. Waiting for an admin. */
    SENDER_CONFIRMED,
    /** An admin approved. Locked. */
    COMPLETED,
    /** The sending branch refused the request (only while REQUESTED). */
    REJECTED,
    /** The receiving branch withdrew the request (only while REQUESTED). */
    CANCELLED
}
