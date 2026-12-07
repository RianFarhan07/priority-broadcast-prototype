package com.example.broadcast.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.broadcast.model.Customer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class BroadcastRegistryTest {

    private final BroadcastRegistry registry = new BroadcastRegistry();

    @Test
    void startsWithNoBroadcast() {
        assertEquals(Optional.empty(), registry.current());
    }

    @Test
    void remembersTheBroadcastItStarted() {
        BroadcastJob job = newJob();

        Optional<BroadcastJob> started = registry.tryStart(() -> job);

        assertSame(job, started.orElseThrow());
        assertSame(job, registry.current().orElseThrow());
    }

    @Test
    void refusesASecondStartWhileOneIsRunning() {
        BroadcastJob running = registry.tryStart(BroadcastRegistryTest::newJob).orElseThrow();
        AtomicInteger startedAgain = new AtomicInteger();

        Optional<BroadcastJob> second = registry.tryStart(() -> {
            startedAgain.incrementAndGet();
            return newJob();
        });

        assertEquals(Optional.empty(), second);
        assertEquals(0, startedAgain.get(), "the starter must not even be called");
        assertSame(running, registry.current().orElseThrow());
    }

    @Test
    void allowsANewStartAfterTheBroadcastFinished() {
        BroadcastJob first = registry.tryStart(BroadcastRegistryTest::newJob).orElseThrow();
        first.finish();

        assertSame(first, registry.current().orElseThrow(), "the last result stays available");
        BroadcastJob second = registry.tryStart(BroadcastRegistryTest::newJob).orElseThrow();

        assertNotSame(first, second);
        assertSame(second, registry.current().orElseThrow());
    }

    @Test
    void keepsThePreviousBroadcastWhenTheStarterFails() {
        BroadcastJob first = registry.tryStart(BroadcastRegistryTest::newJob).orElseThrow();
        first.finish();

        assertThrows(RejectedExecutionException.class, () -> registry.tryStart(() -> {
            throw new RejectedExecutionException("pool is full");
        }));

        assertSame(first, registry.current().orElseThrow());
    }

    @Test
    void onlyOneOfTwoSimultaneousStartsSucceeds() throws Exception {
        ExecutorService requests = Executors.newFixedThreadPool(2);
        CountDownLatch bothReady = new CountDownLatch(2);
        AtomicInteger starterCalls = new AtomicInteger();
        Supplier<BroadcastJob> slowStarter = () -> {
            starterCalls.incrementAndGet();
            pause(100); // widens the window between "check" and "set"
            return newJob();
        };
        try {
            List<Future<Boolean>> results = java.util.stream.IntStream.range(0, 2)
                    .mapToObj(i -> requests.submit(() -> {
                        bothReady.countDown();
                        bothReady.await();
                        return registry.tryStart(slowStarter).isPresent();
                    }))
                    .toList();

            int succeeded = 0;
            for (Future<Boolean> result : results) {
                if (result.get(5, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }

            assertEquals(1, succeeded);
            assertEquals(1, starterCalls.get());
        } finally {
            requests.shutdownNow();
        }
    }

    @Test
    void aDeserializedRegistryStartsClean() throws Exception {
        registry.tryStart(BroadcastRegistryTest::newJob);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(registry);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            BroadcastRegistry copy = (BroadcastRegistry) in.readObject();

            assertTrue(copy.current().isEmpty());
        }
    }

    private static BroadcastJob newJob() {
        return new BroadcastJob(List.of(new Customer("C1", "One", "111")), "hello");
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
