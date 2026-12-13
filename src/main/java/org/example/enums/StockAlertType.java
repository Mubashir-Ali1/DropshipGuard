package org.example.enums;

public enum StockAlertType {
    /** Remaining stock dropped to or below the item's low-stock threshold. */
    LOW_STOCK,
    /** Remaining stock reached zero. */
    OUT_OF_STOCK,
    /** An order was accepted with more units than were in stock. */
    OVERSOLD,
    /** At the current sales rate the item runs out before a new order could arrive. */
    REORDER
}
