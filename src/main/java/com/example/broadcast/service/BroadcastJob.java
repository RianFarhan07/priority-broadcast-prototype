package com.example.broadcast.service;

import static com.example.broadcast.model.DeliveryStatus.FAILED;
import static com.example.broadcast.model.DeliveryStatus.PENDING;
import static com.example.broadcast.model.DeliveryStatus.SENDING;
import static com.example.broadcast.model.DeliveryStatus.SENT;

import com.example.broadcast.model.Customer;
import com.example.broadcast.model.DeliveryStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe state of one broadcast.
 *
 * <p>Written by the single worker thread and read by web request threads. Every method is
 * {@code synchronized} on this object; readers get a {@link BroadcastSnapshot}, never the live map.
 */
public class BroadcastJob {

    private final List<Customer> recipients;
    private final String message;
    private final Map<String, DeliveryStatus> statuses = new LinkedHashMap<>();
    private boolean finished;

    public BroadcastJob(List<Customer> recipients, String message) {
        this.recipients = List.copyOf(recipients);
        this.message = message;
        for (Customer recipient : this.recipients) {
            if (statuses.put(recipient.id(), PENDING) != null) {
                throw new IllegalArgumentException("Duplicate recipient " + recipient.id());
            }
        }
    }

    /** The recipients in sending order. */
    public synchronized List<Customer> recipients() {
        return recipients;
    }

    public synchronized String message() {
        return message;
    }

    public synchronized void markSending(String customerId) {
        requireStatus(customerId, SENDING, PENDING);
        statuses.put(customerId, SENDING);
    }

    public synchronized void markSent(String customerId) {
        requireStatus(customerId, SENT, SENDING);
        statuses.put(customerId, SENT);
    }

    /** Also allowed from PENDING, so that a failure before sending can still be recorded. */
    public synchronized void markFailed(String customerId) {
        requireStatus(customerId, FAILED, PENDING, SENDING);
        statuses.put(customerId, FAILED);
    }

    /**
     * Ends the broadcast. In the same locked step, every message that is neither SENT nor FAILED
     * becomes FAILED, so a finished job never has anything left in flight.
     *
     * @return how many messages were aborted this way
     */
    public synchronized int finish() {
        int aborted = 0;
        for (Map.Entry<String, DeliveryStatus> entry : statuses.entrySet()) {
            if (entry.getValue() == PENDING || entry.getValue() == SENDING) {
                entry.setValue(FAILED);
                aborted++;
            }
        }
        finished = true;
        return aborted;
    }

    public synchronized boolean isFinished() {
        return finished;
    }

    public synchronized BroadcastSnapshot snapshot() {
        return new BroadcastSnapshot(statuses, finished);
    }

    private void requireStatus(String customerId, DeliveryStatus target, DeliveryStatus... allowed) {
        DeliveryStatus current = statuses.get(customerId);
        for (DeliveryStatus status : allowed) {
            if (current == status) {
                return;
            }
        }
        throw new IllegalStateException("Illegal transition " + current + " -> " + target + " for " + customerId);
    }
}
