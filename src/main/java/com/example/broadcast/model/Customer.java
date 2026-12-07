package com.example.broadcast.model;

import java.io.Serializable;

/** A broadcast recipient. Immutable, so it can be shared between threads. */
public record Customer(String id, String name, String phoneNumber) implements Serializable {
}
