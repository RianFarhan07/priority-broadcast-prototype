package com.example.broadcast.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CustomerRepositoryTest {

    private final CustomerRepository repository = new CustomerRepository();

    @Test
    void providesTenCustomersInAFixedOrder() {
        List<Customer> customers = repository.findAll();

        assertEquals(List.of("C01", "C02", "C03", "C04", "C05", "C06", "C07", "C08", "C09", "C10"),
                customers.stream().map(Customer::id).toList());
        assertTrue(customers.stream().allMatch(c -> c.phoneNumber().startsWith("+62 812-0000-00")),
                "phone numbers must be obviously fake");
        assertEquals(10, customers.stream().map(Customer::phoneNumber).distinct().count());
    }

    @Test
    void listCannotBeModified() {
        List<Customer> customers = repository.findAll();

        assertThrows(UnsupportedOperationException.class, () -> customers.remove(0));
    }
}
