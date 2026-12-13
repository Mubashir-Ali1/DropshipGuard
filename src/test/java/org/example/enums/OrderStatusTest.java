package org.example.enums;

import org.junit.jupiter.api.Test;

import static org.example.enums.OrderStatus.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderStatusTest {

    @Test
    void movesForwardAndMaySkipSteps() {
        assertTrue(PENDING.canTransitionTo(ORDERED_FROM_SUPPLIER));
        assertTrue(PENDING.canTransitionTo(SHIPPED));
        assertTrue(SHIPPED.canTransitionTo(DELIVERED));
    }

    @Test
    void neverMovesBackward() {
        assertFalse(SHIPPED.canTransitionTo(PENDING));
        assertFalse(DELIVERED.canTransitionTo(SHIPPED));
    }

    @Test
    void cancelOnlyBeforeShipping() {
        assertTrue(PENDING.canTransitionTo(CANCELLED));
        assertTrue(ORDERED_FROM_SUPPLIER.canTransitionTo(CANCELLED));
        assertFalse(SHIPPED.canTransitionTo(CANCELLED));
        assertFalse(DELIVERED.canTransitionTo(CANCELLED));
    }

    @Test
    void returnOnlyAfterShippingAndEndsWithRefundOrClose() {
        assertTrue(SHIPPED.canTransitionTo(RETURN_REQUESTED));
        assertTrue(DELIVERED.canTransitionTo(RETURN_REQUESTED));
        assertFalse(PENDING.canTransitionTo(RETURN_REQUESTED));
        assertFalse(ORDERED_FROM_SUPPLIER.canTransitionTo(RETURN_REQUESTED));
        assertTrue(RETURN_REQUESTED.canTransitionTo(REFUNDED));
        assertTrue(RETURN_REQUESTED.canTransitionTo(DELIVERED));
        assertFalse(RETURN_REQUESTED.canTransitionTo(SHIPPED));
        assertFalse(RETURN_REQUESTED.canTransitionTo(CANCELLED));
        assertFalse(REFUNDED.canTransitionTo(RETURN_REQUESTED));
        assertTrue(RETURN_REQUESTED.hasShipped());
        assertFalse(PENDING.hasShipped());
    }

    @Test
    void refundAnyTimeAndTerminalStatusesAreFinal() {
        assertTrue(DELIVERED.canTransitionTo(REFUNDED));
        assertTrue(PENDING.canTransitionTo(REFUNDED));
        assertFalse(CANCELLED.canTransitionTo(PENDING));
        assertFalse(REFUNDED.canTransitionTo(DELIVERED));
    }
}
