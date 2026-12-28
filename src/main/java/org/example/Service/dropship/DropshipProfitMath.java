package org.example.Service.dropship;

import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipProfitRules.ExtraCost;
import org.example.entity.DropshipRefund;
import org.example.entity.SupplierClaim;
import org.example.enums.RefundType;
import org.example.enums.SupplierClaimStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * A dropshipping order's sale and profit by the client's formula. Mirrors {@code profitParts} / {@code orderSale} in
 * the frontend's {@code dropship-orders.model.ts}, so server figures match the Dropshipping pages; keep them in step.
 *
 * <ul>
 *   <li>Cancelled: minus the kept loss (a label not voided, fees not credited), 0 when none was kept.</li>
 *   <li>Refunded without refund details (older orders, or marked Refunded from the order form): no income; loses the
 *       costs ticked in the formula's refundLosses.</li>
 *   <li>With refund details: income minus what went back to the buyer; every cost the formula subtracts still counts
 *       (it was really paid), eBay fees minus the fee credit, minus the return label. VAT only on what was kept.
 *       A full refund only keeps the formula's extra costs when refundLosses.extraCosts is ticked.</li>
 *   <li>A recovered supplier claim adds its amount back, whatever the status.</li>
 * </ul>
 */
public final class DropshipProfitMath {

    public static final String CANCELLED = "Cancelled";
    public static final String REFUNDED = "Refunded";

    private DropshipProfitMath() {
    }

    /** price × qty + shipping the buyer paid, whatever the status. */
    public static BigDecimal gross(DropshipOrder o) {
        return nz(o.getItemPrice()).multiply(BigDecimal.valueOf(qty(o))).add(nz(o.getShippingCharged())).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * What the buyer paid in the end: the order amount minus a partial refund. Cancelled and fully refunded orders
     * bring in nothing.
     */
    public static BigDecimal sale(DropshipOrder o) {
        if (CANCELLED.equals(o.getStatus())) {
            return BigDecimal.ZERO.setScale(2);
        }
        DropshipRefund r = o.getRefund();
        if (r != null) {
            if (r.getType() == RefundType.FULL) {
                return BigDecimal.ZERO.setScale(2);
            }
            return gross(o).subtract(nz(r.getAmount())).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        }
        if (REFUNDED.equals(o.getStatus())) {
            return BigDecimal.ZERO.setScale(2);
        }
        return gross(o);
    }

    /** What the supplier gave back (only a recovered claim counts). */
    public static BigDecimal recovered(DropshipOrder o) {
        SupplierClaim c = o.getSupplierClaim();
        return c != null && c.getStatus() == SupplierClaimStatus.RECOVERED ? nz(c.getAmount()).max(BigDecimal.ZERO) : BigDecimal.ZERO;
    }

    /** True for an order marked Refunded without refund details: the formula's refundLosses decide what it lost. */
    public static boolean refundedWithoutDetails(DropshipOrder o) {
        return REFUNDED.equals(o.getStatus()) && o.getRefund() == null;
    }

    /** What a cancelled order still cost (kept in the order form or the extension), 0 when none was kept. */
    public static BigDecimal cancelledLoss(DropshipOrder o) {
        return CANCELLED.equals(o.getStatus()) ? nz(o.getCancelledLoss()).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2);
    }

    public static BigDecimal profit(DropshipOrder o, DropshipProfitRules rules) {
        DropshipProfitRules r = rules == null ? new DropshipProfitRules() : rules;
        if (CANCELLED.equals(o.getStatus())) {
            return cancelledLoss(o).negate();
        }
        DropshipProfitRules.Costs d = r.getDeduct() == null ? new DropshipProfitRules.Costs() : r.getDeduct();
        DropshipProfitRules.RefundLosses lost = r.getRefundLosses() == null ? new DropshipProfitRules.RefundLosses() : r.getRefundLosses();
        BigDecimal itemIncome = nz(o.getItemPrice()).multiply(BigDecimal.valueOf(qty(o)));
        BigDecimal base = itemIncome.add(r.isIncludeShippingCharged() ? nz(o.getShippingCharged()) : BigDecimal.ZERO);
        BigDecimal profit;

        if (refundedWithoutDetails(o)) {
            profit = BigDecimal.ZERO;
            profit = profit.subtract(cost(o.getProductCost(), d.isProductCost() && lost.isProductCost()));
            profit = profit.subtract(cost(o.getShippingCost(), d.isShippingCost() && lost.isShippingCost()));
            profit = profit.subtract(cost(o.getEbayFees(), d.isEbayFees() && lost.isEbayFees()));
            profit = profit.subtract(cost(o.getAdFees(), d.isAdFees() && lost.isAdFees()));
            profit = profit.subtract(cost(o.getVat(), d.isVat() && lost.isVat()));
            profit = profit.subtract(cost(o.getOtherCharges(), d.isOtherCharges() && lost.isOtherCharges()));
            if (lost.isExtraCosts()) {
                profit = profit.subtract(extras(r, o, base));
            }
        } else {
            DropshipRefund f = o.getRefund();
            boolean full = f != null && f.getType() == RefundType.FULL;
            BigDecimal kept = base.subtract(refunded(f, base));
            profit = kept;
            profit = profit.subtract(cost(o.getProductCost(), d.isProductCost()));
            profit = profit.subtract(cost(o.getShippingCost(), d.isShippingCost()));
            profit = profit.subtract(cost(o.getAdFees(), d.isAdFees()));
            profit = profit.subtract(vatKept(o, d.isVat(), kept, base));
            profit = profit.subtract(cost(o.getOtherCharges(), d.isOtherCharges()));
            if (d.isEbayFees()) {
                BigDecimal credit = f == null ? BigDecimal.ZERO : nz(f.getEbayFeeCredit()).max(BigDecimal.ZERO);
                profit = profit.subtract(nz(o.getEbayFees()).max(BigDecimal.ZERO).subtract(credit).max(BigDecimal.ZERO));
            }
            if (!full || lost.isExtraCosts()) {
                profit = profit.subtract(extras(r, o, base));
            }
            if (f != null) {
                profit = profit.subtract(nz(f.getReturnShippingCost()).max(BigDecimal.ZERO));
            }
        }
        return profit.add(recovered(o)).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Everything the order cost, for ROI: the costs the formula subtracted (item, shipping, eBay fees after a credit,
     * other charges, extra costs, return label). Mirrors {@code partsCost(profitParts(o))} in the frontend. Money
     * recovered from the supplier is a return, not a lower cost. Cancelled: 0.
     */
    public static BigDecimal roiCost(DropshipOrder o, DropshipProfitRules rules) {
        DropshipProfitRules r = rules == null ? new DropshipProfitRules() : rules;
        if (CANCELLED.equals(o.getStatus())) {
            return cancelledLoss(o);
        }
        BigDecimal income = BigDecimal.ZERO;
        if (!refundedWithoutDetails(o)) {
            BigDecimal base = nz(o.getItemPrice()).multiply(BigDecimal.valueOf(qty(o)))
                    .add(r.isIncludeShippingCharged() ? nz(o.getShippingCharged()) : BigDecimal.ZERO);
            income = base.subtract(refunded(o.getRefund(), base));
        }
        // profit = income - costs + recovered, so costs = income + recovered - profit
        return income.add(recovered(o)).subtract(profit(o, r)).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * The VAT counted: the order's VAT on the part of the sale that was kept (none after a full refund). The VAT was
     * worked out on the whole sale, so a partial refund lowers it in proportion.
     */
    static BigDecimal vatKept(DropshipOrder o, boolean counted, BigDecimal kept, BigDecimal base) {
        BigDecimal vat = cost(o.getVat(), counted);
        if (vat.signum() == 0 || o.getRefund() == null) {
            return vat;
        }
        if (base.signum() <= 0 || kept.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return vat.multiply(kept).divide(base, 2, RoundingMode.HALF_UP).min(vat);
    }

    /** What the refund takes off the income the formula counts (never more than that income). */
    static BigDecimal refunded(DropshipRefund f, BigDecimal base) {
        if (f == null) {
            return BigDecimal.ZERO;
        }
        if (f.getType() == RefundType.FULL) {
            return base;
        }
        return nz(f.getAmount()).max(BigDecimal.ZERO).min(base);
    }

    private static BigDecimal extras(DropshipProfitRules r, DropshipOrder o, BigDecimal base) {
        BigDecimal total = BigDecimal.ZERO;
        if (r.getExtraCosts() != null) {
            for (ExtraCost e : r.getExtraCosts()) {
                BigDecimal v = extraCost(e, o, base);
                if (v.signum() > 0) {
                    total = total.add(v);
                }
            }
        }
        return total;
    }

    private static BigDecimal cost(BigDecimal value, boolean counted) {
        return counted ? nz(value).max(BigDecimal.ZERO) : BigDecimal.ZERO;
    }

    static BigDecimal extraCost(ExtraCost e, DropshipOrder o, BigDecimal incomeBase) {
        BigDecimal v = nz(e.getValue());
        if (DropshipProfitRules.PERCENT.equals(e.getType())) {
            return incomeBase.multiply(v).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
        }
        if (DropshipProfitRules.PER_UNIT.equals(e.getType())) {
            return v.multiply(BigDecimal.valueOf(Math.max(1, qty(o))));
        }
        return v;
    }

    private static int qty(DropshipOrder o) {
        return o.getQuantity() == null ? 0 : o.getQuantity();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
