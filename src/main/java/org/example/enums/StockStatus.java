package org.example.enums;

/** Derived stock state of an item, shown on stock lists. */
public enum StockStatus {
    IN_STOCK,
    LOW_STOCK,
    OUT_OF_STOCK,
    /** Orders are waiting for stock that has not arrived yet. */
    OVERSOLD
}
