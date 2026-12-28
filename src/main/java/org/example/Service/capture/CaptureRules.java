package org.example.Service.capture;

import org.example.Service.capture.CaptureReading.ItemLine;
import org.example.Service.capture.CaptureReading.MoneyLine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The fixed rules that turn an order page's lines into figures (design section 5): money lines are sorted by their
 * name, the sum is checked against the page's own "Order earnings", order-level costs are split between items by
 * price, and the status comes from the page's texts. Pure functions, no database.
 */
public final class CaptureRules {

    private CaptureRules() {
    }

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    /** Selling-cost line names known to be marketplace fees. Any other name is still a fee, but flagged as new. */
    static final Set<String> KNOWN_FEES = Set.of("transaction fees", "transaction fee", "final value fee", "final value fees",
            "regulatory operating fee", "international fee", "per-order fee", "per order fee", "fixed fee", "fixed fee per order",
            "below standard performance fee", "very high item not as described fee", "high item not as described fee",
            "payment processing fee", "insertion fee", "subtitle fee");

    /** The order's figures after sorting its money lines. Amounts are positive; null postageLabel = no label line. */
    public record Figures(BigDecimal subtotal, BigDecimal sellerPostage, BigDecimal collected, BigDecimal orderTotal,
                          BigDecimal refundToBuyer, BigDecimal refundMarketplacePaid, boolean cancelled, BigDecimal fees,
                          BigDecimal postageLabel, BigDecimal adFees, BigDecimal orderEarnings, List<String> unknownFees) {

        /** Everything under "Selling costs". */
        public BigDecimal sellingCosts() {
            return fees.add(adFees).add(postageLabel == null ? ZERO : postageLabel);
        }

        /** What the seller paid back to the buyer: the refund minus the part the marketplace paid. */
        public BigDecimal sellerRefund() {
            return refundToBuyer.subtract(refundMarketplacePaid).max(ZERO);
        }

        /** What the buyer paid the seller (not the marketplace): the sale plus the seller's own postage. */
        public BigDecimal sellerGross() {
            return subtotal.add(sellerPostage);
        }
    }

    /** Result of the sum check (section 5.3). */
    public enum Check { OK, MISMATCH, NO_EARNINGS }

    // ================================================================ sorting

    /** Name as compared: lower case, no "*", no ":", single spaces. */
    static String norm(String name) {
        return name == null ? "" : name.replace("*", "").replace(":", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static BigDecimal abs(BigDecimal v) {
        return v == null ? ZERO : v.abs().setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean isRefund(String n) {
        return n.equals("refund") || n.startsWith("refund ") && !n.contains("paid");
    }

    /** Sorts the page's money lines into figures (section 5.2). */
    public static Figures figures(List<MoneyLine> lines) {
        BigDecimal subtotal = ZERO, buyerPostage = ZERO, collected = ZERO, collectedLine = null, buyerTotal = null, earnedTotal = null;
        BigDecimal refund = ZERO, marketplacePaid = ZERO, fees = ZERO, ads = ZERO, label = null, earnings = null, buyerSum = ZERO;
        boolean cancelled = false, collectedPostage = false;
        List<String> unknown = new ArrayList<>();
        for (MoneyLine l : lines == null ? List.<MoneyLine>of() : lines) {
            if (l == null) {
                continue;
            }
            String n = norm(l.name());
            BigDecimal a = abs(l.amount());
            String box = l.box() == null ? "" : l.box().trim().toUpperCase(Locale.ROOT);
            switch (box) {
                case CaptureReading.BUYER_PAID -> {
                    if (n.startsWith("order total")) {
                        buyerTotal = a;
                    } else if (n.startsWith("subtotal")) {
                        subtotal = subtotal.add(a);
                        buyerSum = buyerSum.add(a);
                    } else if (n.startsWith("postage") || n.startsWith("shipping")) {
                        buyerPostage = buyerPostage.add(a);
                        buyerSum = buyerSum.add(a);
                    } else if (n.startsWith("order cancelled") || n.startsWith("order canceled")) {
                        cancelled = true;
                        buyerSum = buyerSum.subtract(a);
                    } else if (isRefund(n)) {
                        refund = refund.add(a);
                        buyerSum = buyerSum.subtract(a);
                    } else {
                        // Buyer Protection fee, VAT, sales tax… paid by the buyer, never the seller's income.
                        buyerSum = buyerSum.add(a);
                    }
                }
                case CaptureReading.COLLECTED -> {
                    collected = collected.add(a);
                    if (n.startsWith("postage") || n.startsWith("shipping")) {
                        collectedPostage = true;
                    }
                }
                case CaptureReading.EARNED -> {
                    if (n.startsWith("order total")) {
                        earnedTotal = a;
                    } else if (n.startsWith("order earnings")) {
                        earnings = l.amount() == null ? null : l.amount().setScale(2, RoundingMode.HALF_UP);
                    } else if (n.startsWith("refund") && n.contains("paid")) {
                        marketplacePaid = marketplacePaid.add(a);
                    } else if (n.contains("collected from buyer")) {
                        collectedLine = a;
                    }
                }
                case CaptureReading.SELLING_COSTS -> {
                    if (n.startsWith("selling costs")) {
                        // the box's own total
                    } else if (n.startsWith("postage label") || n.startsWith("shipping label")) {
                        label = (label == null ? ZERO : label).add(a);
                    } else if (n.startsWith("ad fee") || n.startsWith("promoted listing")) {
                        ads = ads.add(a);
                    } else {
                        fees = fees.add(a);
                        if (!KNOWN_FEES.contains(n) && !n.isEmpty()) {
                            unknown.add(l.name().trim());
                        }
                    }
                }
                default -> {
                    // a box the rules don't know: ignored, the sum check shows if it mattered
                }
            }
        }
        if (collected.signum() == 0 && collectedLine != null) {
            collected = collectedLine;
        }
        // Postage the marketplace collected (and handles) isn't the seller's income.
        BigDecimal sellerPostage = collectedPostage ? ZERO : buyerPostage;
        BigDecimal total = earnedTotal != null ? earnedTotal : buyerTotal != null ? buyerTotal : buyerSum.max(ZERO);
        return new Figures(subtotal, sellerPostage, collected, total, refund, marketplacePaid, cancelled, fees, label, ads, earnings,
                List.copyOf(unknown));
    }

    /** Rebuilds the page's "Order earnings" from the lines read: they must agree to the penny (section 5.3). */
    public static Check check(Figures f) {
        if (f.orderEarnings() == null) {
            return Check.NO_EARNINGS;
        }
        BigDecimal rebuilt = rebuiltEarnings(f);
        return rebuilt.subtract(f.orderEarnings()).abs().compareTo(TOLERANCE) <= 0 ? Check.OK : Check.MISMATCH;
    }

    /** Order total − collected from buyer + refund the marketplace paid − selling costs. */
    public static BigDecimal rebuiltEarnings(Figures f) {
        return f.orderTotal().subtract(f.collected()).add(f.refundMarketplacePaid()).subtract(f.sellingCosts());
    }

    /** A refund is full when the seller paid back everything they received for the order. */
    public static boolean fullRefund(Figures f) {
        return f.refundToBuyer().signum() > 0 && f.sellerRefund().add(TOLERANCE).compareTo(f.sellerGross()) >= 0;
    }

    // ================================================================ status

    /** What the page says about the order (section 11.1). */
    public record PageStatus(String status, boolean returnOpen) {
    }

    public static final String PENDING = "Pending";
    public static final String DISPATCHED = "Dispatched";
    public static final String DELIVERED = "Delivered";
    public static final String REFUNDED = "Refunded";
    public static final String CANCELLED = "Cancelled";

    public static PageStatus status(List<String> statusTexts, List<String> banners, Figures f) {
        String texts = join(statusTexts);
        String red = join(banners);
        boolean returnOpen = red.contains("started a return") || red.contains("return request") || red.contains("return opened")
                || texts.contains("awaiting return") || texts.contains("return in progress") || texts.contains("return started");
        String s;
        if (f.cancelled()) {
            s = CANCELLED;
        } else if (f.refundToBuyer().signum() > 0) {
            s = REFUNDED;
        } else if (texts.contains("delivered")) {
            s = DELIVERED;
        } else if (texts.contains("dispatched") || texts.contains("shipped") || texts.contains("in transit") || texts.contains("posted")) {
            s = DISPATCHED;
        } else {
            s = PENDING;
        }
        return new PageStatus(s, returnOpen && !CANCELLED.equals(s));
    }

    /** The status from the page's texts alone (no refund or cancellation): where the parcel is. */
    public static String textStatus(List<String> statusTexts) {
        String texts = join(statusTexts);
        if (texts.contains("delivered")) {
            return DELIVERED;
        }
        if (texts.contains("dispatched") || texts.contains("shipped") || texts.contains("in transit") || texts.contains("posted")) {
            return DISPATCHED;
        }
        return PENDING;
    }

    private static String join(List<String> texts) {
        StringBuilder b = new StringBuilder();
        for (String t : texts == null ? List.<String>of() : texts) {
            if (t != null) {
                b.append(' ').append(t.toLowerCase(Locale.ROOT));
            }
        }
        return b.toString();
    }

    /** How far an order has got: a page update only ever moves an order forward. */
    public static int rank(String status) {
        if (status == null) {
            return 0;
        }
        return switch (status) {
            case PENDING -> 1;
            case "Ordered" -> 2;
            case DISPATCHED, "SHIPPED" -> 3;
            case DELIVERED, "DELIVERED" -> 4;
            default -> 0;
        };
    }

    // ================================================================ splitting

    /** Each item's share of the sale (unit price × quantity), for splitting order-level amounts (section 7). */
    public static List<BigDecimal> weights(List<ItemLine> items) {
        List<BigDecimal> w = new ArrayList<>();
        for (ItemLine i : items) {
            BigDecimal price = i.unitPrice() == null ? BigDecimal.ZERO : i.unitPrice().abs();
            int q = i.quantity() == null || i.quantity() < 1 ? 1 : i.quantity();
            w.add(price.multiply(BigDecimal.valueOf(q)));
        }
        return w;
    }

    /**
     * Splits an amount by the weights, in pennies, so the parts add up exactly (largest remainder). Equal parts when
     * every weight is 0.
     */
    public static List<BigDecimal> split(BigDecimal amount, List<BigDecimal> weights) {
        int n = weights.size();
        List<BigDecimal> out = new ArrayList<>();
        if (n == 0) {
            return out;
        }
        BigDecimal value = amount == null ? ZERO : amount.setScale(2, RoundingMode.HALF_UP);
        if (n == 1) {
            out.add(value);
            return out;
        }
        BigDecimal total = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        long pennies = value.movePointRight(2).longValueExact();
        long[] parts = new long[n];
        double[] remainders = new double[n];
        long given = 0;
        for (int i = 0; i < n; i++) {
            double share = total.signum() == 0 ? 1.0 / n : weights.get(i).doubleValue() / total.doubleValue();
            double exact = pennies * share;
            parts[i] = (long) Math.floor(exact);
            remainders[i] = exact - parts[i];
            given += parts[i];
        }
        long left = pennies - given;
        while (left > 0) {
            int best = 0;
            for (int i = 1; i < n; i++) {
                if (remainders[i] > remainders[best]) {
                    best = i;
                }
            }
            parts[best]++;
            remainders[best] = -1;
            left--;
        }
        for (long p : parts) {
            out.add(BigDecimal.valueOf(p).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY));
        }
        return out;
    }
}
