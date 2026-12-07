package com.example.broadcast.integration;

import java.util.Random;

/**
 * Stand-in for the external API: every call takes a random time and some calls fail.
 *
 * <p>Deliberately not a CDI bean; {@link MessagingGatewayProducer} creates it. All fields are
 * final and {@link Random} is thread safe, so one instance can serve several worker threads.
 */
public class MockMessagingGateway implements MessagingGateway {

    private final Random random;
    private final double failureRate;
    private final long minDelayMs;
    private final long maxDelayMs;
    private final Sleeper sleeper;

    public MockMessagingGateway(Random random, double failureRate, long minDelayMs, long maxDelayMs,
            Sleeper sleeper) {
        this.random = random;
        this.failureRate = failureRate;
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.sleeper = sleeper;
    }

    @Override
    public void send(String phoneNumber, String message) throws MessageSendException, InterruptedException {
        // Both ends of the range are inclusive.
        sleeper.sleep(minDelayMs + random.nextLong(maxDelayMs - minDelayMs + 1));
        if (random.nextDouble() < failureRate) {
            throw new MessageSendException("Simulated provider failure");
        }
    }
}
