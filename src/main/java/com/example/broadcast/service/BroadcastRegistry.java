package com.example.broadcast.service;

import jakarta.enterprise.context.SessionScoped;
import java.io.Serializable;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Remembers the current (or last) broadcast of one browser session, so that it survives a page
 * refresh and a second tab cannot start another one while it runs.
 */
@SessionScoped
public class BroadcastRegistry implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Not serialized: a running job cannot move to another JVM. */
    private transient BroadcastJob current;

    /**
     * Calls {@code starter} only if no broadcast is running. Checking and replacing the current
     * job happen under one lock, so of two simultaneous requests exactly one wins.
     *
     * <p>Lock order is always registry, then job (through {@code isFinished}). The worker only
     * ever takes the job lock, so this cannot deadlock.
     *
     * @return the new job, or empty if a broadcast is still running
     */
    public synchronized Optional<BroadcastJob> tryStart(Supplier<BroadcastJob> starter) {
        if (current != null && !current.isFinished()) {
            return Optional.empty();
        }
        // If the starter throws, the previous job stays in place.
        current = starter.get();
        return Optional.of(current);
    }

    public synchronized Optional<BroadcastJob> current() {
        return Optional.ofNullable(current);
    }
}
