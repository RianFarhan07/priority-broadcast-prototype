package com.example.broadcast.integration;

/** Waiting, made replaceable so that tests do not have to wait. */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis) throws InterruptedException;
}
