package com.example.broadcast.model;

/**
 * Delivery state of one message: PENDING, then SENDING, then SENT or FAILED.
 * SENT and FAILED are final.
 */
public enum DeliveryStatus {
    PENDING,
    SENDING,
    SENT,
    FAILED
}
