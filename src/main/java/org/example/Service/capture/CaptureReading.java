package org.example.Service.capture;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What the order capture extension read from one order detail page. It sends only the lines it found (names and
 * amounts as shown); the sorting rules run on the server ({@link CaptureRules}), so a rule fix needs no new extension.
 * Never contains the buyer's street address, phone or email.
 *
 * @param site           UK or US
 * @param storeUsername  the seller username in the page header
 * @param currency       GBP or USD, from the money format
 * @param statusTexts    the status header and progress steps ("Dispatch by 12 Dec", "Dispatched", "Delivered")
 * @param banners        red banners ("Buyer started a return")
 */
public record CaptureReading(String site, String storeUsername, String orderNumber, LocalDate soldDate, String buyerName,
                             String buyerUsername, String country, String currency, List<ItemLine> items, List<MoneyLine> money,
                             List<String> statusTexts, List<String> banners, String trackingNumber) {

    /** Boxes of the order page a money line can be in. */
    public static final String BUYER_PAID = "BUYER_PAID";
    /** "eBay collected from buyer": Buyer Protection fee, marketplace-handled postage and VAT, US sales tax. */
    public static final String COLLECTED = "COLLECTED";
    /** "What you earned": Order total, collected from buyer, Refund (marketplace paid), Order earnings. */
    public static final String EARNED = "EARNED";
    /** "Selling costs": transaction fees, postage label, ad fees. */
    public static final String SELLING_COSTS = "SELLING_COSTS";

    /**
     * One item of the order.
     *
     * @param availableQuantity what the listing still has for sale (the "(9 available)" next to the quantity), or null
     */
    public record ItemLine(String itemNumber, String title, String variation, Integer quantity, BigDecimal unitPrice,
                           Integer availableQuantity) {
    }

    /** One money line: the box it is in, its name as shown, and the amount (a minus sign may be included). */
    public record MoneyLine(String box, String name, BigDecimal amount) {
    }
}
