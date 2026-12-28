package org.example.enums;

/** The marketplace site a client's store sells on. Decides the money format the extension expects (UK = £, US = $). */
public enum StoreSite {
    UK("GBP"),
    US("USD");

    /** The currency orders from this site are in. */
    public final String currency;

    StoreSite(String currency) {
        this.currency = currency;
    }
}
