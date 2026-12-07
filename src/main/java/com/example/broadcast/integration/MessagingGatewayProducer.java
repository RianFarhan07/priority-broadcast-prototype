package com.example.broadcast.integration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Builds the gateway from environment variables.
 *
 * <p>A producer method (not a bean constructor) so that the configuration is read and logged once,
 * and the gateway can keep its fields final.
 */
@ApplicationScoped
public class MessagingGatewayProducer {

    private static final Logger LOG = Logger.getLogger(MessagingGatewayProducer.class.getName());

    private static final double DEFAULT_FAILURE_RATE = 0.10;
    private static final long DEFAULT_MIN_DELAY_MS = 1000;
    private static final long DEFAULT_MAX_DELAY_MS = 2000;

    record Settings(double failureRate, long minDelayMs, long maxDelayMs) {
    }

    @Produces
    @ApplicationScoped
    public MessagingGateway messagingGateway() {
        Settings settings = readSettings(System.getenv());
        LOG.info(() -> "Mock messaging gateway: failure rate " + settings.failureRate()
                + ", delay " + settings.minDelayMs() + "-" + settings.maxDelayMs() + " ms");
        return new MockMessagingGateway(new Random(), settings.failureRate(), settings.minDelayMs(),
                settings.maxDelayMs(), Thread::sleep);
    }

    /** Reads the settings, replacing every invalid value with its default. */
    static Settings readSettings(Map<String, String> environment) {
        double failureRate = read(environment, "BROADCAST_FAILURE_RATE", DEFAULT_FAILURE_RATE,
                Double::parseDouble, rate -> rate >= 0 && rate <= 1);
        long minDelayMs = read(environment, "BROADCAST_MIN_DELAY_MS", DEFAULT_MIN_DELAY_MS,
                Long::parseLong, delay -> delay >= 0);
        long maxDelayMs = read(environment, "BROADCAST_MAX_DELAY_MS", DEFAULT_MAX_DELAY_MS,
                Long::parseLong, delay -> delay >= 0);
        if (minDelayMs > maxDelayMs) {
            LOG.warning("BROADCAST_MIN_DELAY_MS (" + minDelayMs + ") is greater than BROADCAST_MAX_DELAY_MS ("
                    + maxDelayMs + "); using the default delays " + DEFAULT_MIN_DELAY_MS + "-"
                    + DEFAULT_MAX_DELAY_MS + " ms");
            minDelayMs = DEFAULT_MIN_DELAY_MS;
            maxDelayMs = DEFAULT_MAX_DELAY_MS;
        }
        return new Settings(failureRate, minDelayMs, maxDelayMs);
    }

    private static <T> T read(Map<String, String> environment, String name, T defaultValue,
            Function<String, T> parser, Predicate<T> isValid) {
        String raw = environment.get(name);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            T value = parser.apply(raw.trim());
            if (isValid.test(value)) {
                return value;
            }
        } catch (NumberFormatException e) {
            // Reported below, together with out-of-range values.
        }
        LOG.warning("Invalid value for " + name + ": '" + raw + "'; using the default " + defaultValue);
        return defaultValue;
    }
}
