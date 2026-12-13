package org.example.enums;

/** Where a claim against the supplier of a dropshipping order stands. */
public enum SupplierClaimStatus {
    /** Asked for money back, no answer yet. */
    OPEN("Claim open"),
    /** The supplier paid back (all or part of) what the order cost. */
    RECOVERED("Recovered"),
    /** The supplier refused. */
    REJECTED("Rejected");

    private final String label;

    SupplierClaimStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
