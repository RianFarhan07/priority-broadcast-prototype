package com.example.broadcast.service;

import com.example.broadcast.model.DeliveryStatus;
import java.io.Serializable;
import java.util.Map;

/**
 * A consistent, immutable copy of one broadcast at one moment, keyed by customer id.
 * Every number is derived from the statuses, so the counters cannot disagree with the table.
 */
public record BroadcastSnapshot(Map<String, DeliveryStatus> statuses, boolean finished) implements Serializable {

    public BroadcastSnapshot {
        statuses = Map.copyOf(statuses);
    }

    /** The status for this customer, or {@code null} if the customer is not a recipient. */
    public DeliveryStatus statusOf(String customerId) {
        return statuses.get(customerId);
    }

    public int total() {
        return statuses.size();
    }

    public int sent() {
        return count(DeliveryStatus.SENT);
    }

    public int failed() {
        return count(DeliveryStatus.FAILED);
    }

    public int processed() {
        return sent() + failed();
    }

    /** Processed share of the total, rounded down. */
    public int percent() {
        return total() == 0 ? 0 : processed() * 100 / total();
    }

    private int count(DeliveryStatus status) {
        return (int) statuses.values().stream().filter(status::equals).count();
    }
}
