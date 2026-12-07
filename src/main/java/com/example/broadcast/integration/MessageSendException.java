package com.example.broadcast.integration;

/** The provider did not accept a message. */
public class MessageSendException extends Exception {

    private static final long serialVersionUID = 1L;

    public MessageSendException(String message) {
        super(message);
    }
}
