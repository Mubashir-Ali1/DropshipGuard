package org.example.enums;

/**
 * How an item reaches the buyer, which decides what the app does with it.
 *
 * <ul>
 *   <li>{@link #STOCK}: bought in advance and kept in stock (batches, purchases, FIFO cost, reorder).
 *       Never checked against AliExpress, even if it was originally bought there.</li>
 *   <li>{@link #DROPSHIP}: bought from AliExpress only after an eBay sale and shipped straight to the buyer.
 *       Only these are looked up and (later) watched for price and stock changes.</li>
 * </ul>
 * An eBay item belongs to exactly one type for a client.
 */
public enum SourcingType {
    STOCK,
    DROPSHIP
}
