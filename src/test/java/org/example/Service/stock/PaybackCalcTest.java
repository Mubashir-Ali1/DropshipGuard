package org.example.Service.stock;

import org.example.bean.response.PaybackView;
import org.example.entity.BatchAllocation;
import org.example.entity.OrderRefund;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;
import org.example.enums.OrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PaybackCalcTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 1);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    /** 10 ordered at 10.00 + 10.00 shipping: invested 110, real cost 11.00 a unit. */
    private static StockBatch batch(String id, int ordered, int purchased, int damaged, int remaining) {
        StockBatch b = new StockBatch();
        b.setId(id);
        b.setBatchNumber(1);
        b.setItemCost(bd("10"));
        b.setExtraCost(bd("10"));
        b.setQtyOrdered(ordered);
        b.setQtyPurchased(purchased);
        b.setQtyDamaged(damaged);
        b.setQtyRemaining(remaining);
        b.setPurchaseDate(START);
        return b;
    }

    /** One unit from batch b, sold on START + day: sale, fees, shipping; profit = sale - cost - fees - shipping. */
    private static SalesOrder sale(StockBatch b, int day, String sale, String fees, String ship) {
        SalesOrder o = new SalesOrder();
        o.setId(b.getId() + "-" + day + "-" + sale);
        o.setQuantity(1);
        o.setStatus(OrderStatus.SHIPPED);
        o.setOrderDate(START.plusDays(day).atTime(12, 0));
        o.setSalePrice(bd(sale));
        o.setEbayFees(bd(fees));
        o.setShippingCost(bd(ship));
        BigDecimal cost = b.landedUnitCost();
        o.setAllocations(new ArrayList<>(List.of(new BatchAllocation(b.getId(), 1, 1, cost))));
        o.setCostOfGoods(cost.setScale(2, java.math.RoundingMode.HALF_UP));
        o.setNetProfit(bd(sale).subtract(o.getCostOfGoods()).subtract(bd(fees)).subtract(bd(ship)));
        return o;
    }

    private static PaybackView run(StockBatch b, List<SalesOrder> orders, LocalDate today) {
        return PaybackCalc.finish(new PaybackCalc.Acc("USD").addBatch(b, orders), today);
    }

    @Test
    void paidBackOnTheDayRecoveredReachesInvested() {
        StockBatch b = batch("b1", 10, 10, 0, 4);
        List<SalesOrder> orders = new ArrayList<>();
        for (int d = 1; d <= 6; d++) {
            orders.add(sale(b, d, "30", "4", "5")); // profit 10, brings back 21 each
        }
        PaybackView p = run(b, orders, START.plusDays(20));
        assertEquals("PAID_BACK", p.getStatus());
        assertEquals(bd("110.00"), p.getInvested());
        assertEquals(bd("126.00"), p.getRecovered());
        assertEquals(bd("0.00"), p.getToRecover());
        assertEquals(bd("114.5"), p.getPaybackPct());
        assertEquals(START.plusDays(6), p.getPaidBackOn());
        assertEquals(6, p.getDaysToPayBack());
        assertEquals(bd("44.00"), p.getOnShelf());
        assertEquals(bd("50.0"), p.getRoi());          // 60 profit / 120 spent
        assertEquals(bd("50.0"), p.getProjectedRoi());
        assertEquals(6, p.getSoldUnits());
        assertEquals(4, p.getRemainingUnits());
    }

    @Test
    void stillPayingBackGivesTheDaysAtThePaceSoFar() {
        StockBatch b = batch("b2", 10, 10, 0, 7);
        List<SalesOrder> orders = List.of(sale(b, 2, "30", "4", "5"), sale(b, 4, "30", "4", "5"), sale(b, 6, "30", "4", "5"));
        PaybackView p = run(b, orders, START.plusDays(10));
        assertEquals("PAYING_BACK", p.getStatus());
        assertEquals(bd("63.00"), p.getRecovered());
        assertEquals(bd("47.00"), p.getToRecover());
        // 6.30 a day for 10 days: 47 more takes 8 days -> day 18
        assertEquals(18, p.getProjectedDaysToPayBack());
        assertNull(p.getPaidBackOn());
    }

    @Test
    void lostUnitsAndThinProfitMeanItWontPayBack() {
        // 10 paid for, 2 written off, 8 on sale at 11.25 each (shipping spread over 8)
        StockBatch b = batch("b3", 10, 8, 2, 6);
        List<SalesOrder> orders = List.of(sale(b, 1, "12", "1", "0"), sale(b, 2, "12", "1", "0"));
        PaybackView p = run(b, orders, START.plusDays(5));
        assertEquals(bd("110.00"), p.getInvested());
        assertEquals(bd("20.00"), p.getLost());
        assertEquals(bd("22.00"), p.getRecovered()); // 11 back per unit
        assertEquals("WONT_PAY_BACK", p.getStatus());
        assertEquals(bd("22.00"), p.getShortfall()); // 22 + 6 x 11 = 88 of 110
        assertTrue(p.getProjectedRoi().signum() < 0);
    }

    @Test
    void nothingSoldYet() {
        StockBatch b = batch("b4", 10, 10, 0, 10);
        PaybackView p = run(b, List.of(), START.plusDays(5));
        assertEquals("NO_SALES", p.getStatus());
        assertEquals(bd("110.00"), p.getOnShelf());
        assertNull(p.getRoi());
        assertNull(p.getProjectedRoi());
    }

    @Test
    void cancelledReleasedAndRestockedUnitsDontCount() {
        StockBatch b = batch("b5", 10, 10, 0, 8);
        SalesOrder cancelled = sale(b, 1, "30", "4", "5");
        cancelled.setStatus(OrderStatus.CANCELLED);
        SalesOrder released = sale(b, 2, "30", "4", "5");
        released.setStockReleased(true);
        SalesOrder returned = sale(b, 3, "30", "4", "5");
        OrderRefund r = new OrderRefund();
        r.setRestocked(new ArrayList<>(List.of(new BatchAllocation("b5", 1, 1, b.landedUnitCost()))));
        returned.setRefund(r);
        returned.setCostOfGoods(BigDecimal.ZERO);
        returned.setNetProfit(bd("-6"));
        SalesOrder kept = sale(b, 4, "30", "4", "5");
        PaybackView p = run(b, List.of(cancelled, released, returned, kept), START.plusDays(5));
        assertEquals(1, p.getSoldUnits());                 // only "kept"; the return's unit went back
        assertEquals(bd("15.00"), p.getRecovered());       // 21 from kept, -6 lost on the return
    }

    @Test
    void anOrderFromTwoBatchesIsSplitByCost() {
        StockBatch a = batch("a", 10, 10, 0, 9);
        StockBatch c = batch("c", 10, 10, 0, 9);
        c.setItemCost(bd("20")); // 21.00 a unit
        SalesOrder o = sale(a, 1, "60", "4", "5");
        o.setQuantity(2);
        o.setAllocations(new ArrayList<>(List.of(new BatchAllocation("a", 1, 1, bd("11")), new BatchAllocation("c", 2, 1, bd("21")))));
        o.setCostOfGoods(bd("32"));
        o.setNetProfit(bd("19")); // 60 - 32 - 9
        PaybackView pa = run(a, List.of(o), START.plusDays(5));
        PaybackView pc = run(c, List.of(o), START.plusDays(5));
        assertEquals(bd("17.53"), pa.getRecovered()); // 11/32 of 51
        assertEquals(bd("33.47"), pc.getRecovered()); // 21/32 of 51
        PaybackView both = PaybackCalc.finish(new PaybackCalc.Acc("USD").addBatch(a, List.of(o)).add(new PaybackCalc.Acc("USD").addBatch(c, List.of(o))), START.plusDays(5));
        assertEquals(bd("51.00"), both.getRecovered());
        assertEquals(bd("320.00"), both.getInvested());
    }

    @Test
    void aTotalProjectsEachDeliveryOnItsOwnSales() {
        StockBatch pen = batch("pen", 10, 8, 2, 6);                    // won't pay back: short by 22
        List<SalesOrder> penSales = List.of(sale(pen, 1, "12", "1", "0"), sale(pen, 2, "12", "1", "0"));
        StockBatch cup = batch("cup", 5, 5, 0, 5);                     // nothing sold yet
        cup.setItemCost(bd("20"));
        PaybackCalc.Acc total = new PaybackCalc.Acc("USD").add(new PaybackCalc.Acc("USD").addBatch(pen, penSales))
                .add(new PaybackCalc.Acc("USD").addBatch(cup, List.of()));
        PaybackView p = PaybackCalc.finish(total, START.plusDays(5));
        assertEquals(bd("220.00"), p.getInvested());
        assertEquals("WONT_PAY_BACK", p.getStatus());
        assertEquals(bd("22.00"), p.getShortfall());  // only the pens' gap: the cups aren't judged by the pens' sales
        assertNull(p.getProjectedRoi());              // can't project the cups yet
    }

    @Test
    void aLineWhereNothingArrivedIsAllLost() {
        PaybackView p = PaybackCalc.finish(new PaybackCalc.Acc("USD").addLost(bd("50"), START), START.plusDays(3));
        assertEquals(bd("50.00"), p.getInvested());
        assertEquals(bd("50.00"), p.getLost());
        assertEquals("NO_SALES", p.getStatus());
    }
}
