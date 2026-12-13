package org.example.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Life cycle of a purchase from a supplier. Stock becomes sellable only when the order is RECEIVED.
 * ORDERED -> IN_TRANSIT -> RECEIVED, or CANCELLED before it arrives.
 */
public enum PurchaseOrderStatus {
    ORDERED("Ordered"),
    IN_TRANSIT("In transit"),
    RECEIVED("Received"),
    CANCELLED("Cancelled");

    /** Not received yet: its units count as "incoming". */
    public static final Set<PurchaseOrderStatus> OPEN = EnumSet.of(ORDERED, IN_TRANSIT);

    private final String label;

    PurchaseOrderStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public boolean isOpen() {
        return OPEN.contains(this);
    }

    /**
     * Moves allowed through "update status". RECEIVED is reached only through the receive action
     * (it needs the received quantities) and left only through "undo receive".
     */
    public boolean canMoveTo(PurchaseOrderStatus next) {
        if (next == null || next == this) {
            return false;
        }
        return switch (this) {
            case ORDERED -> next == IN_TRANSIT || next == CANCELLED;
            case IN_TRANSIT -> next == ORDERED || next == CANCELLED;
            case CANCELLED -> next == ORDERED;
            case RECEIVED -> false;
        };
    }
}
