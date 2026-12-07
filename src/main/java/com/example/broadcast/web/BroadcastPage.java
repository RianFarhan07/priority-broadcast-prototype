package com.example.broadcast.web;

import com.example.broadcast.model.Customer;
import com.example.broadcast.model.CustomerRepository;
import com.example.broadcast.model.DeliveryStatus;
import com.example.broadcast.service.BroadcastJob;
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
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/** State and actions of broadcast.xhtml for one browser tab. */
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

    private List<Customer> customers;
    private List<Customer> selectedCustomers;
    private String message;

    private transient BroadcastJob job;

    /** One snapshot per request: every getter reads this field, so one render is consistent. */
    private BroadcastSnapshot snapshot;

    @PostConstruct
    void init() {
        customers = customerRepository.findAll();
        selectedCustomers = new ArrayList<>(customers);
        message = SAMPLE_MESSAGE;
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
            job = broadcastService.start(recipients, message);
            snapshot = job.snapshot();
        } catch (RejectedExecutionException e) {
            LOG.log(Level.WARNING, "The broadcast task was rejected", e);
            addMessage(FacesMessage.SEVERITY_ERROR, "Could not start the broadcast. Please try again.");
        }
    }

    /** Listener of p:poll: takes the next snapshot. */
    public void refresh() {
        // A job that is gone (the field is transient) ends the "running" state, so polling stops.
        snapshot = job == null ? null : job.snapshot();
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
