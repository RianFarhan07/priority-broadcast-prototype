package com.example.broadcast.web;

import com.example.broadcast.model.Customer;
import com.example.broadcast.model.CustomerRepository;
import com.example.broadcast.model.DeliveryStatus;
import com.example.broadcast.service.BroadcastJob;
import com.example.broadcast.service.BroadcastRegistry;
import com.example.broadcast.service.BroadcastService;
import com.example.broadcast.service.BroadcastSnapshot;
import jakarta.annotation.PostConstruct;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.faces.view.ViewScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * State and actions of broadcast.xhtml for one browser tab.
 *
 * <p>The form belongs to the tab (view scope); the running broadcast belongs to the browser session
 * ({@link BroadcastRegistry}). Only request threads use this bean, never the worker.
 */
@Named
@ViewScoped
public class BroadcastPage implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.getLogger(BroadcastPage.class.getName());
    private static final String SAMPLE_MESSAGE = "Hi! Our year-end promo is now live. Reply YES to learn more.";
    private static final String NO_STATUS = "—";

    @Inject
    private CustomerRepository customerRepository;

    @Inject
    private BroadcastService broadcastService;

    @Inject
    private BroadcastRegistry registry;

    private List<Customer> customers;
    private List<Customer> selectedCustomers;
    private String message;

    /**
     * One snapshot per request: it is taken once by an action and every getter reads this field,
     * so the progress bar, the summary and the table of one render always agree.
     */
    private BroadcastSnapshot snapshot;

    @PostConstruct
    void init() {
        customers = customerRepository.findAll();
        selectedCustomers = new ArrayList<>(customers);
        message = SAMPLE_MESSAGE;
        // After a refresh (or in a new tab) show the session's current or last broadcast.
        showCurrentBroadcast();
    }

    public void start() {
        // Table order, not the order in which the boxes were ticked.
        List<Customer> recipients = customers.stream()
                .filter(c -> selectedCustomers != null && selectedCustomers.contains(c))
                .toList();
        // The textarea is "required", but that accepts a message made of spaces only.
        if (message == null || message.isBlank()) {
            addMessage(FacesMessage.SEVERITY_ERROR, "Message is required.");
            return;
        }
        if (recipients.isEmpty()) {
            addMessage(FacesMessage.SEVERITY_ERROR, "Select at least one customer.");
            return;
        }
        try {
            Optional<BroadcastJob> started =
                    registry.tryStart(() -> broadcastService.start(recipients, message));
            if (started.isPresent()) {
                snapshot = started.get().snapshot();
            } else {
                addMessage(FacesMessage.SEVERITY_INFO, "A broadcast is already running in this browser session.");
                showCurrentBroadcast();
            }
        } catch (RejectedExecutionException e) {
            LOG.log(Level.WARNING, "The broadcast task was rejected", e);
            addMessage(FacesMessage.SEVERITY_ERROR, "Could not start the broadcast. Please try again.");
        }
    }

    /** Listener of p:poll. */
    public void refresh() {
        showCurrentBroadcast();
    }

    /** Takes a new snapshot of the session's broadcast and mirrors its input in the form. */
    private void showCurrentBroadcast() {
        Optional<BroadcastJob> current = registry.current();
        current.ifPresent(job -> {
            message = job.message();
            selectedCustomers = new ArrayList<>(job.recipients());
        });
        // No job means not running, which also stops the polling.
        snapshot = current.map(BroadcastJob::snapshot).orElse(null);
    }

    public boolean isRunning() {
        return snapshot != null && !snapshot.finished();
    }

    public int getProgressPercent() {
        return snapshot == null ? 0 : snapshot.percent();
    }

    public String getSummary() {
        if (snapshot == null) {
            return "No broadcast yet";
        }
        return "Processed " + snapshot.processed() + "/" + snapshot.total()
                + " · Sent " + snapshot.sent()
                + " · Failed " + snapshot.failed()
                + " · " + (snapshot.finished() ? "Completed" : "Running…");
    }

    public String statusLabel(Customer customer) {
        DeliveryStatus status = statusOf(customer);
        return status == null ? NO_STATUS : status.name();
    }

    public boolean hasStatus(Customer customer) {
        return statusOf(customer) != null;
    }

    /** The p:tag colour for the status. */
    public String statusSeverity(Customer customer) {
        DeliveryStatus status = statusOf(customer);
        if (status == null) {
            return null;
        }
        return switch (status) {
            case PENDING -> "secondary";
            case SENDING -> "info";
            case SENT -> "success";
            case FAILED -> "danger";
        };
    }

    private DeliveryStatus statusOf(Customer customer) {
        return snapshot == null ? null : snapshot.statusOf(customer.id());
    }

    private void addMessage(FacesMessage.Severity severity, String summary) {
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(severity, summary, null));
    }

    public List<Customer> getCustomers() {
        return customers;
    }

    public List<Customer> getSelectedCustomers() {
        return selectedCustomers;
    }

    public void setSelectedCustomers(List<Customer> selectedCustomers) {
        this.selectedCustomers = selectedCustomers;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
