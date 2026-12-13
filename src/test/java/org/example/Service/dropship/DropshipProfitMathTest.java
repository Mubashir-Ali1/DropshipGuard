package org.example.Service.dropship;

import org.example.Service.dashboard.DashboardMath;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipRefund;
import org.example.entity.SupplierClaim;
import org.example.enums.RefundType;
import org.example.enums.SupplierClaimStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Same numbers as profitParts / orderSale in the frontend's dropship-orders.model.ts. */
class DropshipProfitMathTest {

    private static DropshipOrder order(String status) {
        DropshipOrder o = new DropshipOrder();
        o.setStatus(status);
        o.setItemPrice(new BigDecimal("20"));
        o.setQuantity(2);
        o.setShippingCharged(new BigDecimal("3"));
        o.setProductCost(new BigDecimal("15"));
        o.setShippingCost(new BigDecimal("4"));
        o.setEbayFees(new BigDecimal("5"));
        o.setOtherCharges(new BigDecimal("1"));
        return o;
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void defaultFormula() {
        // 40 + 3 − 15 − 4 − 5 − 1
        assertEquals(d("18.00"), DropshipProfitMath.profit(order("Delivered"), null));
        assertEquals(d("43.00"), DropshipProfitMath.sale(order("Delivered")));
    }

    @Test
    void cancelledCountsNothing() {
        assertEquals(d("0.00"), DropshipProfitMath.profit(order("Cancelled"), null));
        assertEquals(d("0.00"), DropshipProfitMath.sale(order("Cancelled")));
    }

    @Test
    void refundedLosesTheTickedCostsOnly() {
        // default: item cost, shipping and other charges are lost; the eBay fee comes back
        assertEquals(d("-20.00"), DropshipProfitMath.profit(order("Refunded"), null));
        assertEquals(d("0.00"), DropshipProfitMath.sale(order("Refunded")));
    }

    @Test
    void customFormulaWithExtraCosts() {
        DropshipProfitRules r = new DropshipProfitRules();
        r.setIncludeShippingCharged(false);
        r.getDeduct().setOtherCharges(false);
        DropshipProfitRules.ExtraCost pct = new DropshipProfitRules.ExtraCost();
        pct.setType(DropshipProfitRules.PERCENT);
        pct.setValue(d("10"));
        DropshipProfitRules.ExtraCost unit = new DropshipProfitRules.ExtraCost();
        unit.setType(DropshipProfitRules.PER_UNIT);
        unit.setValue(d("0.50"));
        DropshipProfitRules.ExtraCost perOrder = new DropshipProfitRules.ExtraCost();
        perOrder.setType(DropshipProfitRules.PER_ORDER);
        perOrder.setValue(d("0.40"));
        r.setExtraCosts(List.of(pct, unit, perOrder));
        // 40 − 15 − 4 − 5 − 4 (10% of 40) − 1 (2 × 0.50) − 0.40
        assertEquals(d("10.60"), DropshipProfitMath.profit(order("Shipped"), r));
    }

    private static DropshipRefund refund(RefundType type, String amount, String label, String feeCredit) {
        DropshipRefund r = new DropshipRefund();
        r.setType(type);
        r.setAmount(amount == null ? null : d(amount));
        r.setReturnShippingCost(d(label));
        r.setEbayFeeCredit(d(feeCredit));
        r.setItemReturned(d(label).signum() > 0);
        return r;
    }

    private static SupplierClaim claim(SupplierClaimStatus status, String amount) {
        SupplierClaim c = new SupplierClaim();
        c.setStatus(status);
        c.setAmount(d(amount));
        return c;
    }

    @Test
    void fullRefundWithDetailsCountsWhatWasReallyPaid() {
        DropshipOrder o = order("Refunded");
        o.setRefund(refund(RefundType.FULL, "43", "6", "4.60"));
        // 43 − 43 refunded − 15 − 4 − 1 − (5 − 4.60) fee kept − 6 return label
        assertEquals(d("-26.40"), DropshipProfitMath.profit(o, null));
        assertEquals(d("0.00"), DropshipProfitMath.sale(o));
    }

    @Test
    void partialRefundKeepsTheRestOfTheSale() {
        DropshipOrder o = order("Delivered");
        o.setRefund(refund(RefundType.PARTIAL, "10", "0", "0"));
        // 43 − 10 − 15 − 4 − 5 − 1
        assertEquals(d("8.00"), DropshipProfitMath.profit(o, null));
        assertEquals(d("33.00"), DropshipProfitMath.sale(o));
    }

    @Test
    void partialRefundNeverTakesMoreThanTheCountedIncome() {
        DropshipProfitRules r = new DropshipProfitRules();
        r.setIncludeShippingCharged(false);
        DropshipOrder o = order("Delivered");
        o.setRefund(refund(RefundType.PARTIAL, "42", "0", "0"));
        // income 40 (shipping not counted), refund capped at 40 → 0 − 15 − 4 − 5 − 1
        assertEquals(d("-25.00"), DropshipProfitMath.profit(o, r));
        assertEquals(d("1.00"), DropshipProfitMath.sale(o));
    }

    @Test
    void recoveredSupplierMoneyComesBack() {
        DropshipOrder o = order("Refunded");
        o.setRefund(refund(RefundType.FULL, "43", "0", "5"));
        o.setSupplierClaim(claim(SupplierClaimStatus.RECOVERED, "15"));
        // 0 − 15 − 4 − 1 − 0 + 15
        assertEquals(d("-5.00"), DropshipProfitMath.profit(o, null));

        DropshipOrder legacy = order("Refunded");
        legacy.setSupplierClaim(claim(SupplierClaimStatus.RECOVERED, "15"));
        assertEquals(d("-5.00"), DropshipProfitMath.profit(legacy, null));

        DropshipOrder open = order("Delivered");
        open.setSupplierClaim(claim(SupplierClaimStatus.OPEN, "15"));
        assertEquals(d("18.00"), DropshipProfitMath.profit(open, null));

        DropshipOrder kept = order("Delivered");
        kept.setSupplierClaim(claim(SupplierClaimStatus.RECOVERED, "3"));
        assertEquals(d("21.00"), DropshipProfitMath.profit(kept, null));
    }

    @Test
    void fullRefundKeepsExtraCostsOnlyWhenTicked() {
        DropshipProfitRules r = new DropshipProfitRules();
        DropshipProfitRules.ExtraCost perOrder = new DropshipProfitRules.ExtraCost();
        perOrder.setType(DropshipProfitRules.PER_ORDER);
        perOrder.setValue(d("2"));
        r.setExtraCosts(List.of(perOrder));
        DropshipOrder o = order("Refunded");
        o.setRefund(refund(RefundType.FULL, "43", "0", "5"));
        assertEquals(d("-20.00"), DropshipProfitMath.profit(o, r));
        r.getRefundLosses().setExtraCosts(true);
        assertEquals(d("-22.00"), DropshipProfitMath.profit(o, r));
        DropshipOrder p = order("Delivered");
        p.setRefund(refund(RefundType.PARTIAL, "10", "0", "0"));
        // 33 − 25 − 2
        assertEquals(d("6.00"), DropshipProfitMath.profit(p, r));
    }

    @Test
    void dropshipOnlyClientIsScored() {
        DashboardMath.Health h = DashboardMath.health(new DashboardMath.HealthInput(0, d("200"), d("50"), d("25"), d("40"),
                0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        assertEquals("HEALTHY", h.grade());
        assertEquals(100, h.score());

        DashboardMath.Health idle = DashboardMath.health(new DashboardMath.HealthInput(0, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO,
                0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, true));
        assertTrue(idle.reasons().contains("No sales in this period"));

        DashboardMath.Health none = DashboardMath.health(new DashboardMath.HealthInput(0, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO,
                0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, false));
        assertEquals("NOT_STARTED", none.grade());
        assertNull(none.score());
    }
}
