package org.example.enums;

/**
 * Lifecycle of an eBay order inside the SaaS.
 *
 * Normal flow: PENDING -> ORDERED_FROM_SUPPLIER -> SHIPPED -> DELIVERED. Steps may be skipped forward, never backward.
 * Returns: SHIPPED / DELIVERED -> RETURN_REQUESTED, which ends with a refund (REFUNDED) or is closed without one
 * (back to DELIVERED). CANCELLED (only before shipping) and REFUNDED are terminal.
 * A partial refund where the buyer keeps the item does not change the status.
 */
public enum OrderStatus {

    PENDING(1, "Pending"),
    ORDERED_FROM_SUPPLIER(2, "Ordered from supplier"),
    SHIPPED(3, "Shipped"),
    DELIVERED(4, "Delivered"),
    RETURN_REQUESTED(5, "Return requested"),
    CANCELLED(-1, "Cancelled"),
    REFUNDED(-2, "Refunded");

    private final int rank;
    private final String label;

    OrderStatus(int rank, String label) {
        this.rank = rank;
        this.label = label;
    }

    public int getRank() {
        return rank;
    }

    public String getLabel() {
        return label;
    }

    /** Terminal statuses are final; the order no longer holds or waits for stock. */
    public boolean isTerminal() {
        return this == CANCELLED || this == REFUNDED;
    }

    /** The parcel has left: a cancel is no longer possible and units can only come back as a return. */
    public boolean hasShipped() {
        return this == SHIPPED || this == DELIVERED || this == RETURN_REQUESTED;
    }

    public boolean canTransitionTo(OrderStatus next) {
        if (next == null || next == this || isTerminal()) {
            return false;
        }
        if (next == REFUNDED) {
            return true;
        }
        if (next == CANCELLED) {
            return this == PENDING || this == ORDERED_FROM_SUPPLIER;
        }
        if (next == RETURN_REQUESTED) {
            return this == SHIPPED || this == DELIVERED;
        }
        if (this == RETURN_REQUESTED) {
            // The return was closed without a refund (buyer never sent it back, or withdrew the request).
            return next == DELIVERED;
        }
        return next.rank > this.rank;
    }
}
