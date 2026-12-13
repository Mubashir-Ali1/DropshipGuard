package org.example.enums;

/** What to do about an item's stock, most urgent first. */
public enum ReorderStatus {
    /** Will run out before a new order could arrive, or is already out with sales waiting. */
    ORDER_NOW,
    /** Below the reorder point: order within the next few days. */
    ORDER_SOON,
    /** Too little sales history to judge reliably; an estimate is still shown. */
    NOT_ENOUGH_DATA,
    /** Enough stock for now. */
    OK,
    /** Far more stock than sales need. */
    OVERSTOCKED,
    /** No sales in the sales window. */
    NO_SALES,
    /** Left out of suggestions by the user. */
    EXCLUDED
}
