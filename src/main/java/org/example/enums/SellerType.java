package org.example.enums;

/**
 * How the client sells. UK private sellers normally pay no transaction fees (buyers pay a Buyer Protection fee
 * instead), business sellers do: the capture panel uses this to hint when the fees look unusual.
 */
public enum SellerType {
    PRIVATE,
    BUSINESS
}
