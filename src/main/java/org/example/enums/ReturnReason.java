package org.example.enums;

/**
 * Why the buyer asked for money back. On eBay the reason decides who usually pays the return label:
 * the buyer for a change of mind (when the listing says so), the seller for every other reason.
 */
public enum ReturnReason {
    CHANGED_MIND("Changed their mind", false),
    NOT_AS_DESCRIBED("Not as described", true),
    ARRIVED_DAMAGED("Arrived damaged or faulty", true),
    WRONG_ITEM("Wrong item sent", true),
    NOT_RECEIVED("Never arrived", true),
    OTHER("Other", false);

    private final String label;
    /** True when eBay normally makes the seller pay for the return. */
    private final boolean sellerPaysReturn;

    ReturnReason(String label, boolean sellerPaysReturn) {
        this.label = label;
        this.sellerPaysReturn = sellerPaysReturn;
    }

    public String getLabel() {
        return label;
    }

    public boolean isSellerPaysReturn() {
        return sellerPaysReturn;
    }
}
