package com.example.broadcast.service;

import static com.example.broadcast.model.DeliveryStatus.FAILED;
import static com.example.broadcast.model.DeliveryStatus.PENDING;
import static com.example.broadcast.model.DeliveryStatus.SENDING;
import static com.example.broadcast.model.DeliveryStatus.SENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.broadcast.model.Customer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class BroadcastJobTest {

    private final BroadcastJob job = new BroadcastJob(customers(4), "hello");

    @Test
    void everyRecipientStartsAsPending() {
        BroadcastSnapshot snapshot = job.snapshot();

        assertEquals(4, snapshot.total());
        assertTrue(snapshot.statuses().values().stream().allMatch(PENDING::equals));
        assertEquals(0, snapshot.processed());
        assertEquals(0, snapshot.percent());
        assertFalse(snapshot.finished());
        assertFalse(job.isFinished());
    }

    @Test
    void keepsRecipientsInOrderAndIgnoresLaterChangesToTheInputList() {
        List<Customer> input = new ArrayList<>(customers(3));
        BroadcastJob created = new BroadcastJob(input, "hello");

        input.clear();

        assertEquals(customers(3), created.recipients());
        assertEquals("hello", created.message());
    }

    @Test
    void rejectsTheSameCustomerTwice() {
        Customer customer = customers(1).get(0);

        assertThrows(IllegalArgumentException.class,
                () -> new BroadcastJob(List.of(customer, customer), "hello"));
    }

    @Test
    void followsPendingSendingSent() {
        job.markSending("C1");
        assertEquals(SENDING, job.snapshot().statusOf("C1"));

        job.markSent("C1");
        assertEquals(SENT, job.snapshot().statusOf("C1"));
    }

    @Test
    void canFailFromSendingAndFromPending() {
        job.markSending("C1");
        job.markFailed("C1");
        job.markFailed("C2");

        assertEquals(FAILED, job.snapshot().statusOf("C1"));
        assertEquals(FAILED, job.snapshot().statusOf("C2"));
    }

    @Test
    void rejectsIllegalTransitions() {
        assertThrows(IllegalStateException.class, () -> job.markSent("C1"), "PENDING to SENT");

        job.markSending("C1");
        assertThrows(IllegalStateException.class, () -> job.markSending("C1"), "SENDING to SENDING");

        job.markSent("C1");
        assertThrows(IllegalStateException.class, () -> job.markSending("C1"), "SENT to SENDING");
        assertThrows(IllegalStateException.class, () -> job.markSent("C1"), "SENT to SENT");
        assertThrows(IllegalStateException.class, () -> job.markFailed("C1"), "SENT to FAILED");

        job.markFailed("C2");
        assertThrows(IllegalStateException.class, () -> job.markSending("C2"), "FAILED to SENDING");
        assertThrows(IllegalStateException.class, () -> job.markFailed("C2"), "FAILED to FAILED");

        assertThrows(IllegalStateException.class, () -> job.markSending("nobody"), "unknown recipient");
    }

    @Test
    void countersAndPercentComeFromTheStatuses() {
        BroadcastJob three = new BroadcastJob(customers(3), "hello");
        three.markSending("C1");
        three.markSent("C1");

        assertEquals(33, three.snapshot().percent(), "percent is rounded down");

        three.markSending("C2");
        three.markFailed("C2");
        three.markSending("C3");

        BroadcastSnapshot snapshot = three.snapshot();
        assertEquals(3, snapshot.total());
        assertEquals(1, snapshot.sent());
        assertEquals(1, snapshot.failed());
        assertEquals(2, snapshot.processed());
        assertEquals(66, snapshot.percent());
    }

    @Test
    void someoneWhoIsNotARecipientHasNoStatus() {
        assertEquals(null, job.snapshot().statusOf("nobody"));
    }

    @Test
    void snapshotDoesNotChangeAfterItWasTaken() {
        BroadcastSnapshot before = job.snapshot();

        job.markSending("C1");
        job.markSent("C1");
        job.finish();

        assertEquals(PENDING, before.statusOf("C1"));
        assertEquals(0, before.processed());
        assertFalse(before.finished());
    }

    @Test
    void snapshotCannotBeModified() {
        BroadcastSnapshot snapshot = job.snapshot();

        assertThrows(UnsupportedOperationException.class, () -> snapshot.statuses().put("C1", SENT));
    }

    @Test
    void snapshotSurvivesSerialization() throws Exception {
        job.markSending("C1");
        BroadcastSnapshot snapshot = job.snapshot();

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(snapshot);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(snapshot, in.readObject());
        }
    }

    @Test
    void finishFailsEverythingThatIsNotDoneYet() {
        job.markSending("C1");
        job.markSent("C1");
        job.markSending("C2");

        int aborted = job.finish();

        BroadcastSnapshot snapshot = job.snapshot();
        assertEquals(3, aborted);
        assertTrue(snapshot.finished());
        assertTrue(job.isFinished());
        assertEquals(SENT, snapshot.statusOf("C1"), "a final status is kept");
        assertEquals(FAILED, snapshot.statusOf("C2"), "was SENDING");
        assertEquals(FAILED, snapshot.statusOf("C3"), "was PENDING");
        assertEquals(FAILED, snapshot.statusOf("C4"), "was PENDING");
        assertEquals(100, snapshot.percent());
    }

    @Test
    void snapshotsStayConsistentWhileAnotherThreadWrites() throws Exception {
        List<Customer> many = customers(5_000);
        BroadcastJob busy = new BroadcastJob(many, "hello");
        CountDownLatch readerIsReading = new CountDownLatch(1);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try {
            Future<?> writing = writer.submit(() -> {
                readerIsReading.await();
                for (int i = 0; i < many.size(); i++) {
                    String id = many.get(i).id();
                    busy.markSending(id);
                    if (i % 10 == 0) {
                        busy.markFailed(id);
                    } else {
                        busy.markSent(id);
                    }
                }
                busy.finish();
                return null;
            });

            int lastProcessed = 0;
            BroadcastSnapshot snapshot;
            do {
                snapshot = busy.snapshot();
                readerIsReading.countDown();
                long sending = snapshot.statuses().values().stream().filter(SENDING::equals).count();

                assertEquals(snapshot.sent() + snapshot.failed(), snapshot.processed());
                assertTrue(snapshot.processed() <= snapshot.total());
                assertTrue(snapshot.processed() >= lastProcessed, "processed went backwards");
                assertTrue(sending <= 1, "more than one message in flight");
                if (snapshot.finished()) {
                    assertEquals(snapshot.total(), snapshot.processed());
                }
                lastProcessed = snapshot.processed();
            } while (!snapshot.finished());

            writing.get(5, TimeUnit.SECONDS);
            assertEquals(500, snapshot.failed());
            assertEquals(4_500, snapshot.sent());
        } finally {
            writer.shutdownNow();
        }
    }

    private static List<Customer> customers(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> new Customer("C" + i, "Customer " + i, "+62 812-0000-" + i))
                .toList();
    }
}
