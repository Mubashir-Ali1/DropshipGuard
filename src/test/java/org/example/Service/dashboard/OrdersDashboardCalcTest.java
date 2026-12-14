package org.example.Service.dashboard;

import org.example.bean.response.OrdersDashboardView;
import org.example.bean.response.OrdersDashboardView.ItemRow;
import org.example.bean.response.OrdersDashboardView.Kpis;
import org.example.entity.OrderRefund;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.enums.RefundType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrdersDashboardCalcTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 12);

    /** sale 30, fees 4, ship 5, cost 10 -> earning 21, profit 11. */
    private static SalesOrder order(String item, OrderStatus status, LocalDate date) {
        SalesOrder o = new SalesOrder();
        o.setId(item + date + status);
        o.setItemId(item);
        o.setItemTitle("Item " + item);
        o.setQuantity(1);
        o.setSalePrice(new BigDecimal("30"));
        o.setEbayFees(new BigDecimal("4"));
        o.setShippingCost(new BigDecimal("5"));
        o.setCostOfGoods(new BigDecimal("10"));
        o.setNetProfit(new BigDecimal("11"));
        o.setStatus(status);
        o.setOrderDate(date.atTime(10, 0));
        o.setShortageQty(0);
        o.setStatusHistory(new ArrayList<>(List.of(new OrderStatusChange(status, date.atTime(10, 0), null))));
        return o;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void kpisOfPlainSales() {
        Kpis k = OrdersDashboardCalc.kpis(List.of(order("a", OrderStatus.DELIVERED, TODAY), order("a", OrderStatus.PENDING, TODAY)));
        assertEquals(2, k.getOrders());
        assertEquals(bd("60.00"), k.getSales());
        assertEquals(bd("42.00"), k.getOrderEarning());
        assertEquals(bd("22.00"), k.getNetProfit());
        assertEquals(bd("0.00"), k.getFormulaAdjustment());
        assertEquals(bd("36.7"), k.getMargin());
        assertEquals(bd("21.00"), k.getAvgOrderValue());
        assertEquals(bd("13.3"), k.getFeeRate());
        assertEquals(1, k.getShippedOrders());
        assertEquals(bd("0.0"), k.getReturnRate());
    }

    @Test
    void roiIsProfitOverEverythingSpent() {
        // Each order: kept 30, profit 11 -> spent 19 (item 10 + fees 4 + shipping 5).
        List<SalesOrder> orders = List.of(order("a", OrderStatus.DELIVERED, TODAY), order("a", OrderStatus.PENDING, TODAY),
                order("b", OrderStatus.CANCELLED, TODAY));
        Kpis k = OrdersDashboardCalc.kpis(orders);
        assertEquals(bd("38.00"), k.getRoiCost());
        assertEquals(bd("57.9"), k.getRoi());
        ItemRow a = OrdersDashboardCalc.items(orders).get(0);
        assertEquals(bd("38.00"), a.getRoiCost());
        assertEquals(bd("57.9"), a.getRoi());
        assertEquals(bd("0"), OrdersDashboardCalc.roiCost(orders.get(2)));
        assertNull(OrdersDashboardCalc.kpis(List.of(orders.get(2))).getRoi());
    }

    @Test
    void itemsBelowTheRoiTargetLeaveOutLosses() {
        SalesOrder low = order("low", OrderStatus.DELIVERED, TODAY);
        low.setNetProfit(bd("2"));   // spent 28 -> 7.1%
        SalesOrder mid = order("mid", OrderStatus.DELIVERED, TODAY);
        mid.setNetProfit(bd("5"));   // spent 25 -> 20%
        SalesOrder loss = order("loss", OrderStatus.DELIVERED, TODAY);
        loss.setNetProfit(bd("-3"));
        List<ItemRow> items = OrdersDashboardCalc.items(List.of(order("a", OrderStatus.DELIVERED, TODAY), low, mid, loss));
        List<ItemRow> below = OrdersDashboardCalc.belowRoiTarget(items, 25);
        assertEquals(List.of("low", "mid"), below.stream().map(ItemRow::getItemId).toList());
        assertEquals(bd("7.1"), below.get(0).getRoi());
        assertEquals(List.of("low"), OrdersDashboardCalc.belowRoiTarget(items, 10).stream().map(ItemRow::getItemId).toList());
    }

    @Test
    void cancelledOrdersOnlyCountAsCancelled() {
        Kpis k = OrdersDashboardCalc.kpis(List.of(order("a", OrderStatus.CANCELLED, TODAY)));
        assertEquals(0, k.getOrders());
        assertEquals(1, k.getCancelled());
        assertEquals(bd("0.00"), k.getSales());
        assertNull(k.getMargin());
        assertNull(k.getAvgOrderValue());
        assertNull(k.getReturnRate());
    }

    @Test
    void refundWithReturnCountsAsLossAndReturn() {
        SalesOrder o = order("a", OrderStatus.REFUNDED, TODAY);
        o.getStatusHistory().add(0, new OrderStatusChange(OrderStatus.DELIVERED, TODAY.atTime(9, 0), null));
        OrderRefund r = new OrderRefund();
        r.setType(RefundType.FULL);
        r.setAmount(bd("30"));
        r.setItemReturned(true);
        r.setReturnShippingCost(bd("6"));
        r.setEbayFeeCredit(bd("3.5"));
        o.setRefund(r);
        o.setCostOfGoods(BigDecimal.ZERO);
        o.setNetProfit(bd("-11.50"));
        Kpis k = OrdersDashboardCalc.kpis(List.of(o));
        assertEquals(bd("-11.50"), k.getOrderEarning()); // 30 - 4 - 5 - 30 - 6 + 3.5
        assertEquals(bd("-11.50"), k.getNetProfit());
        assertEquals(bd("0.50"), k.getEbayFees());
        assertEquals(bd("11.00"), k.getShipping());
        assertEquals(1, k.getReturnedOrders());
        assertEquals(bd("100.0"), k.getReturnRate());
        assertNull(k.getMargin()); // nothing kept from sales
    }

    @Test
    void formulaAdjustmentShowsClientShare() {
        SalesOrder o = order("a", OrderStatus.DELIVERED, TODAY);
        o.setNetProfit(bd("7.70")); // client keeps 30% of 11
        Kpis k = OrdersDashboardCalc.kpis(List.of(o));
        assertEquals(bd("-3.30"), k.getFormulaAdjustment());
        assertEquals(bd("3.30"), OrdersDashboardCalc.waterfall(k).getFormulaAdjustment());
    }

    @Test
    void seriesHasEveryBucketEvenWithoutOrders() {
        LocalDate from = TODAY.minusDays(6);
        List<OrdersDashboardView.SeriesPoint> s = OrdersDashboardCalc.series(List.of(order("a", OrderStatus.DELIVERED, TODAY)),
                from, TODAY, DashboardMath.Granularity.DAY);
        assertEquals(7, s.size());
        assertEquals(0, s.get(0).getOrders());
        assertEquals(1, s.get(6).getOrders());
    }

    @Test
    void itemsRankedAndLossesExplained() {
        SalesOrder bad = order("b", OrderStatus.DELIVERED, TODAY);
        bad.setShippingCost(bd("25"));
        bad.setNetProfit(bd("-9"));
        List<ItemRow> items = OrdersDashboardCalc.items(List.of(order("a", OrderStatus.DELIVERED, TODAY), bad));
        assertEquals("a", OrdersDashboardCalc.top(items).get(0).getItemId());
        List<ItemRow> losses = OrdersDashboardCalc.losses(items);
        assertEquals(1, losses.size());
        assertEquals("Shipping takes 83% of the sale", losses.get(0).getCause());
    }

    @Test
    void toShipOldestFirstAndLateCount() {
        List<SalesOrder> all = List.of(order("a", OrderStatus.PENDING, TODAY), order("b", OrderStatus.ORDERED_FROM_SUPPLIER, TODAY.minusDays(5)),
                order("c", OrderStatus.SHIPPED, TODAY.minusDays(9)));
        OrdersDashboardView.ToShip t = OrdersDashboardCalc.toShip(all, TODAY);
        assertEquals(2, t.getCount());
        assertEquals(1, t.getLate());
        assertEquals(5, t.getOldestAgeDays());
        assertEquals("b", t.getOrders().get(0).getItemTitle().substring(5));
    }

    @Test
    void bestDayNeedsAPeriodAndAProfit() {
        List<SalesOrder> orders = List.of(order("a", OrderStatus.DELIVERED, TODAY), order("a", OrderStatus.DELIVERED, TODAY),
                order("a", OrderStatus.DELIVERED, TODAY.minusDays(1)));
        assertNull(OrdersDashboardCalc.bestDay(orders, 2));
        OrdersDashboardView.BestDay b = OrdersDashboardCalc.bestDay(orders, 7);
        assertEquals(TODAY, b.getDate());
        assertEquals(bd("22.00"), b.getNetProfit());
        SalesOrder loss = order("a", OrderStatus.DELIVERED, TODAY);
        loss.setNetProfit(bd("-1"));
        assertNull(OrdersDashboardCalc.bestDay(List.of(loss), 7));
    }

    @Test
    void attentionListsWhatMatters() {
        SalesOrder late = order("a", OrderStatus.PENDING, TODAY.minusDays(3));
        SalesOrder ret = order("b", OrderStatus.RETURN_REQUESTED, TODAY.minusDays(10));
        ret.setReturnRequestedAt(TODAY.minusDays(8).atStartOfDay());
        SalesOrder loss = order("c", OrderStatus.DELIVERED, TODAY);
        loss.setNetProfit(bd("-4"));
        SalesOrder waiting = order("d", OrderStatus.PENDING, TODAY);
        waiting.setShortageQty(2);
        List<SalesOrder> all = List.of(late, ret, loss, waiting);
        List<SalesOrder> current = List.of(late, loss, waiting);
        Kpis now = OrdersDashboardCalc.kpis(current);
        Kpis before = OrdersDashboardCalc.kpis(List.of());
        var toShip = OrdersDashboardCalc.toShip(all, TODAY);
        var losses = OrdersDashboardCalc.losses(OrdersDashboardCalc.items(current));
        List<OrdersDashboardView.Attention> a = OrdersDashboardCalc.attention(all, current, now, before, toShip, losses, null, TODAY, "USD");
        List<String> keys = a.stream().map(OrdersDashboardView.Attention::getKey).toList();
        assertEquals(List.of("late-shipping", "open-returns", "losses", "waiting"), keys);
        assertEquals("danger", a.get(1).getTone()); // open 8 days
        assertTrue(a.get(2).getTitle().startsWith("1 order(s) sold at a loss"));
    }

    @Test
    void feeRiseFlaggedOnlyWithAPreviousPeriod() {
        SalesOrder pricey = order("a", OrderStatus.DELIVERED, TODAY);
        pricey.setEbayFees(bd("6"));
        Kpis now = OrdersDashboardCalc.kpis(List.of(pricey));
        Kpis before = OrdersDashboardCalc.kpis(List.of(order("a", OrderStatus.DELIVERED, TODAY.minusDays(20))));
        var empty = new OrdersDashboardView.ToShip();
        assertTrue(OrdersDashboardCalc.attention(List.of(), List.of(), now, before, empty, List.of(), null, TODAY, "USD")
                .stream().anyMatch(x -> x.getKey().equals("fee-rise")));
        assertTrue(OrdersDashboardCalc.attention(List.of(), List.of(), now, OrdersDashboardCalc.kpis(List.of()), empty, List.of(), null, TODAY, "USD")
                .stream().noneMatch(x -> x.getKey().equals("fee-rise")));
    }

    @Test
    void ordersWithoutNetProfitFallBackToEarningMinusCost() {
        SalesOrder o = order("a", OrderStatus.DELIVERED, TODAY);
        o.setNetProfit(null);
        assertEquals(bd("11"), OrdersDashboardCalc.profit(o));
        assertFalse(OrdersDashboardCalc.in(new SalesOrder(), TODAY, TODAY));
        assertTrue(OrdersDashboardCalc.sameCurrency(o, "USD"));
        o.setCurrencyType("gbp");
        assertFalse(OrdersDashboardCalc.sameCurrency(o, "USD"));
        assertTrue(OrdersDashboardCalc.sameCurrency(o, "GBP"));
        assertNotNull(LocalDateTime.now());
    }
}
