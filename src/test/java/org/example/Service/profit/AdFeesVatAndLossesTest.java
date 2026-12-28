package org.example.Service.profit;

import org.example.Service.dashboard.ClientRoiCalc;
import org.example.Service.dashboard.OrdersDashboardCalc;
import org.example.Service.dropship.DropshipProfitMath;
import org.example.bean.response.OrdersDashboardView.Kpis;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipRefund;
import org.example.entity.OrderRefund;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.enums.RefundType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Ad fees, VAT and the loss kept on a cancelled order count in profit and ROI (design 13.4, 11.4), the same way in
 * dropshipping, stock and the dashboards; the client's monthly ads cost is spread over the days of each month.
 */
class AdFeesVatAndLossesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    /** 2 × 20 + 3 shipping; cost 15, label 4, fees 5, other 1; ad fees 2, VAT 7.17. */
    private static DropshipOrder drop(String status) {
        DropshipOrder o = new DropshipOrder();
        o.setStatus(status);
        o.setItemPrice(d("20"));
        o.setQuantity(2);
        o.setShippingCharged(d("3"));
        o.setProductCost(d("15"));
        o.setShippingCost(d("4"));
        o.setEbayFees(d("5"));
        o.setOtherCharges(d("1"));
        o.setAdFees(d("2"));
        o.setVat(d("7.17"));
        return o;
    }

    @Test
    void dropshipProfitTakesOffAdFeesAndVat() {
        // 43 − 15 − 4 − 5 − 1 − 2 − 7.17
        assertEquals(d("8.83"), DropshipProfitMath.profit(drop("Delivered"), null));
        // costs = 43 − 8.83
        assertEquals(d("34.17"), DropshipProfitMath.roiCost(drop("Delivered"), null));
    }

    @Test
    void aFormulaCanLeaveAdFeesAndVatOut() {
        DropshipProfitRules r = new DropshipProfitRules();
        r.getDeduct().setAdFees(false);
        r.getDeduct().setVat(false);
        assertEquals(d("18.00"), DropshipProfitMath.profit(drop("Delivered"), r));
    }

    @Test
    void vatOnlyOnWhatWasKept() {
        DropshipOrder partial = drop("Delivered");
        DropshipRefund half = new DropshipRefund();
        half.setType(RefundType.PARTIAL);
        half.setAmount(d("21.50"));
        partial.setRefund(half);
        // kept 21.50 − 15 − 4 − 5 − 1 − 2 − VAT 3.59 (half of 7.17)
        assertEquals(d("-9.09"), DropshipProfitMath.profit(partial, null));

        DropshipOrder full = drop("Refunded");
        DropshipRefund all = new DropshipRefund();
        all.setType(RefundType.FULL);
        full.setRefund(all);
        // nothing kept, no VAT: − 15 − 4 − 5 − 1 − 2
        assertEquals(d("-27.00"), DropshipProfitMath.profit(full, null));

        // Marked Refunded without details: the ad fee and VAT aren't lost by default.
        assertEquals(d("-20.00"), DropshipProfitMath.profit(drop("Refunded"), null));
    }

    @Test
    void aCancelledOrderCountsOnlyItsKeptLoss() {
        DropshipOrder o = drop("Cancelled");
        assertEquals(d("0.00"), DropshipProfitMath.profit(o, null));
        assertEquals(d("0.00"), DropshipProfitMath.roiCost(o, null));
        o.setCancelledLoss(d("3.38"));
        assertEquals(d("-3.38"), DropshipProfitMath.profit(o, null));
        assertEquals(d("3.38"), DropshipProfitMath.roiCost(o, null));
        assertEquals(d("0.00"), DropshipProfitMath.sale(o));
    }

    /** 2 units for 50.00, cost 10.00 each, fees 6.50, label 4.00, other 1.50, ad fees 2.00, VAT 8.33. */
    private static SalesOrder stock() {
        SalesOrder o = new SalesOrder();
        o.setClientId("c1");
        o.setQuantity(2);
        o.setSalePrice(d("50.00"));
        o.setEbayFees(d("6.50"));
        o.setShippingCost(d("4.00"));
        o.setOtherCharges(d("1.50"));
        o.setAdFees(d("2.00"));
        o.setVat(d("8.33"));
        o.setShortageQty(0);
        o.setAllocations(new ArrayList<>(List.of(new BatchAllocation("b1", 1, 2, d("10.00")))));
        return o;
    }

    @Test
    void stockProfitTakesOffAdFeesAndVat() {
        SalesOrder o = stock();
        new ProfitCalculator(new ProfitFormulaEvaluator()).apply(o, new Client(), BigDecimal.ZERO);
        // 50 − 20 − 6.50 − 2 − 8.33 − 4 − 1.50
        assertEquals(d("7.67"), o.getNetProfit());
        assertEquals("Sale − Item cost − Marketplace fees − Ad fees − VAT − Shipping − Other charges", o.getProfitFormulaUsed());
    }

    @Test
    void stockVatFollowsARefundAndTheOldFreeTextFormulaStillTakesThemOff() {
        SalesOrder o = stock();
        OrderRefund ref = new OrderRefund();
        ref.setType(RefundType.PARTIAL);
        ref.setAmount(d("25.00"));
        ref.setReturnShippingCost(BigDecimal.ZERO);
        o.setRefund(ref);
        assertEquals(d("4.17"), ProfitCalculator.vatKept(o, o.netRevenue()));

        Client legacy = new Client();
        legacy.setProfitFormula("salePrice - costOfGoods");
        SalesOrder f = stock();
        new ProfitCalculator(new ProfitFormulaEvaluator()).apply(f, legacy, BigDecimal.ZERO);
        // 50 − 20, then − 2 ad fees − 8.33 VAT
        assertEquals(d("19.67"), f.getNetProfit());
    }

    private static SalesOrder dashboardOrder(OrderStatus status) {
        SalesOrder o = new SalesOrder();
        o.setItemId("i1");
        o.setQuantity(1);
        o.setSalePrice(d("30"));
        o.setEbayFees(d("4"));
        o.setAdFees(d("1"));
        o.setVat(d("5"));
        o.setShippingCost(d("5"));
        o.setCostOfGoods(d("10"));
        o.setNetProfit(d("5"));
        o.setStatus(status);
        o.setOrderDate(LocalDate.of(2026, 12, 1).atTime(10, 0));
        o.setShortageQty(0);
        return o;
    }

    @Test
    void theStockDashboardShowsAdFeesVatAndCancelledLosses() {
        SalesOrder cancelled = dashboardOrder(OrderStatus.CANCELLED);
        cancelled.setCancelledLoss(d("3.38"));
        Kpis k = OrdersDashboardCalc.kpis(List.of(dashboardOrder(OrderStatus.DELIVERED), cancelled));
        assertEquals(1, k.getOrders());
        assertEquals(1, k.getCancelled());
        assertEquals(d("30.00"), k.getSales());
        assertEquals(d("1.00"), k.getAdFees());
        assertEquals(d("5.00"), k.getVat());
        assertEquals(d("3.38"), k.getCancelledLoss());
        // 5 profit − 3.38 kept loss
        assertEquals(d("1.62"), k.getNetProfit());
        // earning 30 − 4 − 1 − 5 = 20; profit 5 = 20 − 10 cost − 5 VAT: nothing left for the formula to explain
        assertEquals(d("20.00"), k.getOrderEarning());
        assertEquals(d("0.00"), k.getFormulaAdjustment());
        // costs: 30 − 5 = 25, plus the loss
        assertEquals(d("28.38"), k.getRoiCost());
    }

    @Test
    void theMonthlyAdsCostIsSpreadOverTheDays() {
        BigDecimal monthly = d("31.00");
        assertEquals(d("31.00"), ClientRoiCalc.adsCost(monthly, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
        assertEquals(d("10.00"), ClientRoiCalc.adsCost(monthly, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)));
        // 1 day of December (31.00 / 31) + all of January (31.00)
        assertEquals(d("32.00"), ClientRoiCalc.adsCost(monthly, LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 31)));
        assertEquals(d("0.00"), ClientRoiCalc.adsCost(null, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
    }
}
