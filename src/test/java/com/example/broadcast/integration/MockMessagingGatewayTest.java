package com.example.broadcast.integration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.broadcast.integration.MessagingGatewayProducer.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class MockMessagingGatewayTest {

    private static final Sleeper NO_WAIT = millis -> { };
    private static final Settings DEFAULTS = new Settings(0.10, 1000, 2000);

    @Test
    void failureRateZeroNeverFails() {
        MockMessagingGateway gateway = new MockMessagingGateway(new Random(1), 0.0, 1000, 2000, NO_WAIT);

        for (int i = 0; i < 1_000; i++) {
            assertDoesNotThrow(() -> gateway.send("+62 812-0000-0001", "hello"));
        }
    }

    @Test
    void failureRateOneAlwaysFails() {
        MockMessagingGateway gateway = new MockMessagingGateway(new Random(1), 1.0, 1000, 2000, NO_WAIT);

        for (int i = 0; i < 1_000; i++) {
            MessageSendException failure = assertThrows(MessageSendException.class,
                    () -> gateway.send("+62 812-0000-0001", "hello"));
            assertEquals("Simulated provider failure", failure.getMessage());
        }
    }

    @Test
    void delayAlwaysStaysWithinTheConfiguredRange() throws Exception {
        List<Long> delays = new ArrayList<>();
        MockMessagingGateway gateway = new MockMessagingGateway(new Random(7), 0.0, 1000, 2000, delays::add);

        for (int i = 0; i < 10_000; i++) {
            gateway.send("+62 812-0000-0001", "hello");
        }

        assertEquals(10_000, delays.size());
        assertTrue(delays.stream().allMatch(d -> d >= 1000 && d <= 2000), "delay out of range");
        assertTrue(delays.stream().anyMatch(d -> d < 1100), "lower end of the range never used");
        assertTrue(delays.stream().anyMatch(d -> d > 1900), "upper end of the range never used");
    }

    @Test
    void equalMinAndMaxGiveAFixedDelay() throws Exception {
        List<Long> delays = new ArrayList<>();
        MockMessagingGateway gateway = new MockMessagingGateway(new Random(7), 0.0, 5, 5, delays::add);

        gateway.send("+62 812-0000-0001", "hello");

        assertEquals(List.of(5L), delays);
    }

    @Test
    void sameSeedGivesTheSameDelaysAndOutcomes() throws Exception {
        assertEquals(trace(42), trace(42));
    }

    @Test
    void defaultFailureRateFailsRoughlyOneCallInTen() throws Exception {
        MockMessagingGateway gateway = new MockMessagingGateway(new Random(123), 0.10, 0, 0, NO_WAIT);

        int failures = 0;
        for (int i = 0; i < 10_000; i++) {
            try {
                gateway.send("+62 812-0000-0001", "hello");
            } catch (MessageSendException e) {
                failures++;
            }
        }

        assertTrue(failures >= 800 && failures <= 1200, "unexpected failure count: " + failures);
    }

    @Test
    void emptyEnvironmentGivesTheDefaults() {
        assertEquals(DEFAULTS, MessagingGatewayProducer.readSettings(Map.of()));
    }

    @Test
    void validEnvironmentValuesAreUsed() {
        Settings settings = MessagingGatewayProducer.readSettings(Map.of(
                "BROADCAST_FAILURE_RATE", "0.5",
                "BROADCAST_MIN_DELAY_MS", "10",
                "BROADCAST_MAX_DELAY_MS", "20"));

        assertEquals(new Settings(0.5, 10, 20), settings);
    }

    @Test
    void boundaryValuesAreAccepted() {
        assertEquals(new Settings(0.0, 0, 0), MessagingGatewayProducer.readSettings(Map.of(
                "BROADCAST_FAILURE_RATE", "0",
                "BROADCAST_MIN_DELAY_MS", "0",
                "BROADCAST_MAX_DELAY_MS", "0")));
        assertEquals(1.0, MessagingGatewayProducer.readSettings(
                Map.of("BROADCAST_FAILURE_RATE", "1")).failureRate());
    }

    @Test
    void invalidFailureRateFallsBackToTheDefault() {
        for (String bad : List.of("abc", "-0.1", "1.5", "NaN", "Infinity")) {
            Settings settings = MessagingGatewayProducer.readSettings(Map.of("BROADCAST_FAILURE_RATE", bad));

            assertEquals(DEFAULTS, settings, "value: " + bad);
        }
    }

    @Test
    void invalidDelayFallsBackToTheDefault() {
        for (String bad : List.of("abc", "-1", "1.5")) {
            assertEquals(DEFAULTS, MessagingGatewayProducer.readSettings(
                    Map.of("BROADCAST_MIN_DELAY_MS", bad)), "min: " + bad);
            assertEquals(DEFAULTS, MessagingGatewayProducer.readSettings(
                    Map.of("BROADCAST_MAX_DELAY_MS", bad)), "max: " + bad);
        }
    }

    @Test
    void minimumAboveMaximumFallsBackToBothDefaultDelays() {
        Settings settings = MessagingGatewayProducer.readSettings(Map.of(
                "BROADCAST_FAILURE_RATE", "0.5",
                "BROADCAST_MIN_DELAY_MS", "500",
                "BROADCAST_MAX_DELAY_MS", "100"));

        assertEquals(new Settings(0.5, 1000, 2000), settings);
    }

    @Test
    void blankValuesCountAsNotSet() {
        List<LogRecord> warnings = warningsWhileReading(Map.of(
                "BROADCAST_FAILURE_RATE", " ",
                "BROADCAST_MIN_DELAY_MS", ""));

        assertTrue(warnings.isEmpty());
    }

    @Test
    void invalidValueIsReportedAsAWarning() {
        List<LogRecord> warnings = warningsWhileReading(Map.of("BROADCAST_FAILURE_RATE", "abc"));

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getMessage().contains("BROADCAST_FAILURE_RATE"));
    }

    private static List<String> trace(long seed) throws InterruptedException {
        List<String> trace = new ArrayList<>();
        MockMessagingGateway gateway = new MockMessagingGateway(
                new Random(seed), 0.5, 1000, 2000, millis -> trace.add("slept " + millis));
        for (int i = 0; i < 50; i++) {
            try {
                gateway.send("+62 812-0000-0001", "hello");
                trace.add("sent");
            } catch (MessageSendException e) {
                trace.add("failed");
            }
        }
        return trace;
    }

    private static List<LogRecord> warningsWhileReading(Map<String, String> environment) {
        List<LogRecord> warnings = new ArrayList<>();
        Handler collector = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel() == Level.WARNING) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger logger = Logger.getLogger(MessagingGatewayProducer.class.getName());
        logger.addHandler(collector);
        try {
            MessagingGatewayProducer.readSettings(environment);
        } finally {
            logger.removeHandler(collector);
        }
        return warnings;
    }
}
