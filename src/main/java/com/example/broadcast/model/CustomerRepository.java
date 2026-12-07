package com.example.broadcast.model;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;

/** Mock customer data. The list order is the order in which messages are sent. */
@ApplicationScoped
public class CustomerRepository {

    private static final List<Customer> CUSTOMERS = List.of(
            new Customer("C01", "Budi Santoso", "+62 812-0000-0001"),
            new Customer("C02", "Siti Rahmawati", "+62 812-0000-0002"),
            new Customer("C03", "Andi Pratama", "+62 812-0000-0003"),
            new Customer("C04", "Dewi Lestari", "+62 812-0000-0004"),
            new Customer("C05", "Rudi Hartono", "+62 812-0000-0005"),
            new Customer("C06", "Maya Sari", "+62 812-0000-0006"),
            new Customer("C07", "Agus Setiawan", "+62 812-0000-0007"),
            new Customer("C08", "Rina Wulandari", "+62 812-0000-0008"),
            new Customer("C09", "Fajar Nugroho", "+62 812-0000-0009"),
            new Customer("C10", "Lina Marlina", "+62 812-0000-0010"));

    public List<Customer> findAll() {
        return CUSTOMERS;
    }
}
