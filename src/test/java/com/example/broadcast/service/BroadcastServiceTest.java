package com.example.broadcast.service;

import static com.example.broadcast.model.DeliveryStatus.FAILED;
import static com.example.broadcast.model.DeliveryStatus.SENDING;
import static com.example.broadcast.model.DeliveryStatus.SENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.broadcast.integration.MessageSendException;
import com.example.broadcast.integration.MessagingGateway;
import com.example.broadcast.model.Customer;
import com.example.broadcast.model.DeliveryStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class BroadcastServiceTest {

    private static final List<Customer> RECIPIENTS = List.of(
            new Customer("C1", "One", "111"),
            new Customer("C2", "Two", "222"),
            new Customer("C3", "Three", "333"));

    /** Errors that escape the worker end up here instead of on stderr. */
    private final List<Throwable> uncaught = new CopyOnWriteArrayList<>();

    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "broadcast-test-worker");
        thread.setUncaughtExceptionHandler((t, error) -> uncaught.add(error));
        return thread;
    });

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void everyMessageIsSentWhenTheGatewayAccepts() throws Exception {
        BroadcastJob job = service((phone, message) -> { }).start(RECIPIENTS, "hello");

        awaitWorker();

        assertEquals(List.of(SENT, SENT, SENT), statuses(job));
        assertTrue(job.isFinished());
    }

    @Test
    void everyMessageFailsWhenTheGatewayRejects() throws Exception {
        BroadcastJob job = service((phone, message) -> {
            throw new MessageSendException("no");
        }).start(RECIPIENTS, "hello");

        awaitWorker();

        assertEquals(List.of(FAILED, FAILED, FAILED), statuses(job));
        assertTrue(job.isFinished());
    }

    @Test
    void aRuntimeExceptionFailsOnlyThatMessage() throws Exception {
        BroadcastJob job = service((phone, message) -> {
            if (phone.equals("222")) {
                throw new IllegalStateException("unexpected bug in the client library");
            }
        }).start(RECIPIENTS, "hello");

        awaitWorker();

        assertEquals(List.of(SENT, FAILED, SENT), statuses(job));
        assertTrue(job.isFinished());
    }

    @Test
    void anErrorStillLeavesTheJobFinishedWithNothingInFlight() throws Exception {
        AssertionError boom = new AssertionError("boom");
        BroadcastJob job = service((phone, message) -> {
            if (phone.equals("222")) {
                throw boom;
            }
        }).start(RECIPIENTS, "hello");

        awaitWorker();
        for (int i = 0; i < 100 && uncaught.isEmpty(); i++) {
            Thread.sleep(10);
        }

        assertTrue(job.isFinished());
        assertEquals(List.of(SENT, FAILED, FAILED), statuses(job));
        assertEquals(List.of(boom), uncaught, "the Error is not swallowed");
    }

    @Test
    void sendsOneAtATimeInTheOrderGiven() throws Exception {
        AtomicReference<BroadcastJob> current = new AtomicReference<>();
        CountDownLatch jobKnown = new CountDownLatch(1);
        List<String> calls = new CopyOnWriteArrayList<>();
        List<Long> inFlight = new CopyOnWriteArrayList<>();
        List<DeliveryStatus> statusDuringSend = new CopyOnWriteArrayList<>();

        current.set(service((phone, message) -> {
            jobKnown.await();
            BroadcastSnapshot snapshot = current.get().snapshot();
            calls.add(phone + ":" + message);
            inFlight.add(snapshot.statuses().values().stream().filter(SENDING::equals).count());
            statusDuringSend.add(snapshot.statusOf("C" + phone.charAt(0)));
        }).start(RECIPIENTS, "hello"));
        jobKnown.countDown();
        awaitWorker();

        assertEquals(List.of("111:hello", "222:hello", "333:hello"), calls);
        assertEquals(List.of(1L, 1L, 1L), inFlight);
        assertEquals(List.of(SENDING, SENDING, SENDING), statusDuringSend);
    }

    @Test
    void startReturnsWithoutWaitingForTheGateway() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        BroadcastService service = service((phone, message) -> release.await());

        BroadcastJob job = service.start(RECIPIENTS, "hello");

        assertFalse(job.isFinished(), "start must not run the broadcast on the calling thread");
        release.countDown();
        awaitWorker();
        assertTrue(job.isFinished());
    }

    @Test
    void interruptingTheWorkerFailsTheRemainingMessages() throws Exception {
        CountDownLatch secondCallStarted = new CountDownLatch(1);
        BroadcastJob job = service((phone, message) -> {
            if (phone.equals("222")) {
                secondCallStarted.countDown();
                Thread.sleep(60_000);
            }
        }).start(RECIPIENTS, "hello");
        assertTrue(secondCallStarted.await(5, TimeUnit.SECONDS));

        executor.shutdownNow(); // interrupts the worker
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "worker did not stop");

        assertTrue(job.isFinished());
        assertEquals(List.of(SENT, FAILED, FAILED), statuses(job));
    }

    @Test
    void anInterruptBetweenTwoMessagesStopsTheBroadcast() throws Exception {
        List<String> calls = new ArrayList<>();
        AtomicBoolean flagRestored = new AtomicBoolean();
        BroadcastService service = new BroadcastService(task -> {
            task.run();
            // The worker ran on this thread, so the restored flag is visible here.
            flagRestored.set(Thread.interrupted());
        }, (phone, message) -> {
            calls.add(phone);
            Thread.currentThread().interrupt();
        });

        BroadcastJob job = service.start(RECIPIENTS, "hello");

        assertEquals(List.of("111"), calls);
        assertEquals(List.of(SENT, FAILED, FAILED), statuses(job));
        assertTrue(job.isFinished());
        assertTrue(flagRestored.get(), "interrupt flag must be restored");
    }

    @Test
    void rejectsAnEmptyRecipientListOrABlankMessage() throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        BroadcastService service = service((phone, message) -> calls.add(phone));

        assertThrows(IllegalArgumentException.class, () -> service.start(List.of(), "hello"));
        assertThrows(IllegalArgumentException.class, () -> service.start(null, "hello"));
        assertThrows(IllegalArgumentException.class, () -> service.start(RECIPIENTS, "  "));
        assertThrows(IllegalArgumentException.class, () -> service.start(RECIPIENTS, null));

        awaitWorker();
        assertEquals(List.of(), calls);
    }

    @Test
    void aRejectedTaskIsReportedToTheCaller() {
        BroadcastService service = new BroadcastService(task -> {
            throw new RejectedExecutionException("pool is full");
        }, (phone, message) -> { });

        assertThrows(RejectedExecutionException.class, () -> service.start(RECIPIENTS, "hello"));
    }

    private BroadcastService service(MessagingGateway gateway) {
        return new BroadcastService(executor, gateway);
    }

    private void awaitWorker() throws InterruptedException {
        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "worker did not finish");
    }

    private static List<DeliveryStatus> statuses(BroadcastJob job) {
        BroadcastSnapshot snapshot = job.snapshot();
        return job.recipients().stream().map(c -> snapshot.statusOf(c.id())).toList();
    }
}
