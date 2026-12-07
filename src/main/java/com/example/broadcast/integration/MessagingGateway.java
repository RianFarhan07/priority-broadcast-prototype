package com.example.broadcast.integration;

/** The external messaging provider (WhatsApp, Facebook, ...) as seen by this application. */
public interface MessagingGateway {

    /**
     * Sends one message and blocks until the provider answers.
     *
     * @throws MessageSendException when the provider fails to accept the message
     * @throws InterruptedException when the calling thread is interrupted while waiting
     */
    void send(String phoneNumber, String message) throws MessageSendException, InterruptedException;
}
