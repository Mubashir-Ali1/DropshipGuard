package org.example.Service.profit;

import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipProfitRules.ExtraCost;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Profit of one stock order by the client's structured formula (Stock orders → Profit formula).
 *
 * <pre>
 * profit = sale kept (sale price − refund)
 *          − item cost (units not put back into stock) − marketplace fees (less refund credit) − ad fees − VAT
 *          − shipping label (+ return label) − other charges        (each can be left out)
 *          − extra costs: % of the sale kept, an amount per order, or an amount per unit
 * </pre>
 * The frontend mirrors this in {@code stock-profit.ts}; both must stay in step.
 */
public final class StockProfitMath {

    private StockProfitMath() {
    }

    /** profit and the part of it that is "other costs" (other charges + extra costs actually subtracted). */
    public record Result(BigDecimal profit, BigDecimal otherCosts) {
    }

    public static Result compute(DropshipProfitRules rules, BigDecimal saleKept, int quantity, BigDecimal costOfGoods,
                                 BigDecimal fees, BigDecimal shipping, BigDecimal otherCharges) {
        return compute(rules, saleKept, quantity, costOfGoods, fees, BigDecimal.ZERO, BigDecimal.ZERO, shipping, otherCharges);
    }

    /** @param vat the VAT on the sale kept (already lowered by a refund) */
    public static Result compute(DropshipProfitRules rules, BigDecimal saleKept, int quantity, BigDecimal costOfGoods,
                                 BigDecimal fees, BigDecimal adFees, BigDecimal vat, BigDecimal shipping, BigDecimal otherCharges) {
        DropshipProfitRules r = rules == null ? new DropshipProfitRules() : rules;
        DropshipProfitRules.Costs d = r.getDeduct() == null ? new DropshipProfitRules.Costs() : r.getDeduct();
        BigDecimal sale = nz(saleKept);
        BigDecimal profit = sale;
        if (d.isProductCost()) {
            profit = profit.subtract(nz(costOfGoods));
        }
        if (d.isEbayFees()) {
            profit = profit.subtract(nz(fees));
        }
        if (d.isAdFees()) {
            profit = profit.subtract(nz(adFees).max(BigDecimal.ZERO));
        }
        if (d.isVat()) {
            profit = profit.subtract(nz(vat).max(BigDecimal.ZERO));
        }
        if (d.isShippingCost()) {
            profit = profit.subtract(nz(shipping));
        }
        BigDecimal other = d.isOtherCharges() ? nz(otherCharges) : BigDecimal.ZERO;
        BigDecimal extras = BigDecimal.ZERO;
        if (r.getExtraCosts() != null) {
            for (ExtraCost e : r.getExtraCosts()) {
                extras = extras.add(extraAmount(e, sale, quantity));
            }
        }
        profit = profit.subtract(other).subtract(extras);
        return new Result(profit.setScale(2, RoundingMode.HALF_UP), other.add(extras).setScale(2, RoundingMode.HALF_UP));
    }

    static BigDecimal extraAmount(ExtraCost e, BigDecimal sale, int quantity) {
        if (e == null || e.getValue() == null || e.getValue().signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (DropshipProfitRules.PERCENT.equals(e.getType())) {
            return sale.max(BigDecimal.ZERO).multiply(e.getValue()).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        }
        if (DropshipProfitRules.PER_UNIT.equals(e.getType())) {
            return e.getValue().multiply(BigDecimal.valueOf(Math.max(0, quantity)));
        }
        return e.getValue();
    }

    /** "Sale − Item cost − eBay fees − Shipping − Other charges − Packaging 0.50 per order", stored on each order. */
    public static String sentence(DropshipProfitRules rules) {
        DropshipProfitRules r = rules == null ? new DropshipProfitRules() : rules;
        DropshipProfitRules.Costs d = r.getDeduct() == null ? new DropshipProfitRules.Costs() : r.getDeduct();
        List<String> parts = new ArrayList<>();
        parts.add("Sale");
        if (d.isProductCost()) parts.add("Item cost");
        if (d.isEbayFees()) parts.add("Marketplace fees");
        if (d.isAdFees()) parts.add("Ad fees");
        if (d.isVat()) parts.add("VAT");
        if (d.isShippingCost()) parts.add("Shipping");
        if (d.isOtherCharges()) parts.add("Other charges");
        if (r.getExtraCosts() != null) {
            for (ExtraCost e : r.getExtraCosts()) {
                String v = e.getValue() == null ? "0" : e.getValue().stripTrailingZeros().toPlainString();
                parts.add(e.getLabel() + " " + switch (e.getType() == null ? "" : e.getType()) {
                    case DropshipProfitRules.PERCENT -> v + "% of sale";
                    case DropshipProfitRules.PER_UNIT -> e.getValue().setScale(2, RoundingMode.HALF_UP).toPlainString() + " per unit";
                    default -> (e.getValue() == null ? "0" : e.getValue().setScale(2, RoundingMode.HALF_UP).toPlainString()) + " per order";
                });
            }
        }
        return String.join(" − ", parts);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
