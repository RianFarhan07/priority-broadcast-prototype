package com.example.broadcast.service;

import com.example.broadcast.integration.MessageSendException;
import com.example.broadcast.integration.MessagingGateway;
import com.example.broadcast.model.Customer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs broadcasts in the background: one task per broadcast that sends the messages one after
 * another on a thread owned by the application server.
 *
 * <p>The worker only touches plain objects (the job, the customers) and the application scoped
 * gateway. It never sees JSF or any request, view or session scoped bean.
 */
@ApplicationScoped
public class BroadcastService {

    private static final Logger LOG = Logger.getLogger(BroadcastService.class.getName());

    /** The default managed executor of the server (java:comp/DefaultManagedExecutorService). */
    @Resource
    private ManagedExecutorService managedExecutor;

    @Inject
    private MessagingGateway gateway;

    private Executor executor;

    public BroadcastService() {
    }

    /** For tests, which have no container to inject from. */
    BroadcastService(Executor executor, MessagingGateway gateway) {
        this.executor = executor;
        this.gateway = gateway;
    }

    @PostConstruct
    void useManagedExecutor() {
        executor = managedExecutor;
    }

    /**
     * Creates a broadcast and hands it to a background thread. Returns immediately.
     *
     * @param recipients the customers to send to, in sending order
     * @throws IllegalArgumentException if there are no recipients or the message is blank
     * @throws java.util.concurrent.RejectedExecutionException if the server cannot accept the task
     */
    public BroadcastJob start(List<Customer> recipients, String message) {
        if (recipients == null || recipients.isEmpty()) {
            throw new IllegalArgumentException("At least one recipient is required");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("The message must not be blank");
        }
        BroadcastJob job = new BroadcastJob(recipients, message);
        executor.execute(() -> process(job));
        return job;
    }

    private void process(BroadcastJob job) {
        LOG.info(() -> "Broadcast started: " + job.recipients().size() + " recipient(s)");
        try {
            for (Customer recipient : job.recipients()) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                deliver(job, recipient);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.log(Level.WARNING, "Broadcast interrupted", e);
        } finally {
            // Always runs, also after an unexpected Error, so no job stays "running" forever.
            int aborted = job.finish();
            BroadcastSnapshot result = job.snapshot();
            LOG.info(() -> "Broadcast finished: " + result.sent() + " sent, " + result.failed()
                    + " failed (" + aborted + " aborted) of " + result.total());
        }
    }

    private void deliver(BroadcastJob job, Customer recipient) throws InterruptedException {
        try {
            job.markSending(recipient.id());
            gateway.send(recipient.phoneNumber(), job.message());
            job.markSent(recipient.id());
            LOG.info(() -> "Message to " + recipient.id() + ": SENT");
        } catch (MessageSendException e) {
            job.markFailed(recipient.id());
            LOG.info(() -> "Message to " + recipient.id() + ": FAILED (" + e.getMessage() + ")");
        } catch (RuntimeException e) {
            // One broken message must not stop the rest of the batch.
            job.markFailed(recipient.id());
            LOG.log(Level.WARNING, "Message to " + recipient.id() + ": FAILED (unexpected error)", e);
        }
    }
}
