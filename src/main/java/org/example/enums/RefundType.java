package org.example.enums;

/** FULL gives back everything the buyer paid; PARTIAL gives back part of it. */
public enum RefundType {
    FULL("Full refund"),
    PARTIAL("Partial refund");

    private final String label;

    RefundType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
