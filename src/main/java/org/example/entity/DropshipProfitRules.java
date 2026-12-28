package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * How profit is counted for a client's dropshipping orders (Dropshipping orders page and dashboard).
 *
 * <pre>
 * profit = item price × qty  [+ shipping the buyer paid]
 *          − item cost − shipping cost − marketplace fee − ad fees − VAT − other charges   (each one can be left out)
 *          − extra costs (% of sale, per order or per unit)
 * </pre>
 * Cancelled orders count only their kept loss (a label not voided, fees not credited), as a negative profit.
 * Refunded orders bring in nothing and lose the costs ticked in {@link #refundLosses}.
 * The same rules live in the frontend ({@code dropship-orders.model.ts}); both must stay in step.
 */
@Data
@NoArgsConstructor
public class DropshipProfitRules {

    public static final String PERCENT = "percent";
    public static final String PER_ORDER = "perOrder";
    public static final String PER_UNIT = "perUnit";

    /** Count the shipping the buyer paid as income. The item price × quantity always counts. */
    private boolean includeShippingCharged = true;
    /** Order columns subtracted from the income. */
    private Costs deduct = new Costs();
    /** Costs that aren't typed per order, e.g. "Promoted listing 5%" or "Packaging 0.40 per order". */
    private List<ExtraCost> extraCosts = new ArrayList<>();
    /** On a refunded order the buyer gets the money back; these costs are lost (only if also deducted). */
    private RefundLosses refundLosses = new RefundLosses();

    @Data
    @NoArgsConstructor
    public static class Costs {
        private boolean productCost = true;
        private boolean shippingCost = true;
        private boolean ebayFees = true;
        /** Promoted listing fees charged on the order. */
        private boolean adFees = true;
        /** VAT the seller owes on the sale (client's VAT setting). */
        private boolean vat = true;
        private boolean otherCharges = true;
    }

    @Data
    @NoArgsConstructor
    public static class RefundLosses {
        private boolean productCost = true;
        private boolean shippingCost = true;
        /** eBay normally credits its final value fee when an order is refunded. */
        private boolean ebayFees = false;
        /** The marketplace credits the ad fee when the sale is refunded. */
        private boolean adFees = false;
        /** No sale kept, no VAT owed. */
        private boolean vat = false;
        private boolean otherCharges = true;
        private boolean extraCosts = false;
    }

    @Data
    @NoArgsConstructor
    public static class ExtraCost {
        private String id;
        private String label;
        /** percent (of the order's income), perOrder or perUnit. */
        private String type;
        private BigDecimal value;
    }
}
