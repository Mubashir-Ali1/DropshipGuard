package org.example.enums;

/**
 * The client's VAT on sales. STANDARD: 20% included in the price, so VAT = 1/6 of what the buyer paid the seller.
 * FLAT_RATE: the client's flat rate percent of the gross. Only orders on or after the client's "VAT from" date count.
 */
public enum VatMode {
    NONE,
    STANDARD,
    FLAT_RATE
}
