package org.example.Service.dashboard;

import org.example.bean.response.OrdersDashboardView.Heatmap;
import org.example.bean.response.OrdersDashboardView.Returns;
import org.example.bean.response.OrdersDashboardView.ShippingSpeed;
import org.example.entity.OrderRefund;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrdersInsightsCalcTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 13); // a Friday
    private static int seq;

    private static SalesOrder order(String item, LocalDateTime placed, OrderStatus created) {
        SalesOrder o = new SalesOrder();
        o.setId("o" + (++seq));
        o.setItemId(item);
        o.setItemTitle("Item " + item);
        o.setQuantity(1);
        o.setSalePrice(new BigDecimal("30"));
        o.setEbayFees(new BigDecimal("4"));
        o.setShippingCost(new BigDecimal("5"));
        o.setCostOfGoods(new BigDecimal("10"));
        o.setNetProfit(new BigDecimal("11"));
        o.setStatus(created);
        o.setOrderDate(placed);
        o.setStatusHistory(new ArrayList<>(List.of(new OrderStatusChange(created, placed, "Order created"))));
        return o;
    }

    private static SalesOrder shippedAfter(String item, LocalDateTime placed, long hours) {
        SalesOrder o = order(item, placed, OrderStatus.PENDING);
        o.getStatusHistory().add(new OrderStatusChange(OrderStatus.SHIPPED, placed.plusHours(hours), null));
        o.setStatus(OrderStatus.SHIPPED);
        return o;
    }

    @Test
    void shippingSpeedFromStatusTimes() {
        LocalDateTime t = TODAY.minusDays(5).atTime(9, 0);
        SalesOrder fast = shippedAfter("a", t, 3);       // same day
        SalesOrder ok = shippedAfter("a", t, 20);        // next day
        SalesOrder slow = shippedAfter("a", t, 80);      // 3+ days
        slow.getStatusHistory().add(new OrderStatusChange(OrderStatus.DELIVERED, t.plusHours(80 + 48), null));
        slow.setStatus(OrderStatus.DELIVERED);
        SalesOrder recordedLate = order("a", t, OrderStatus.SHIPPED); // created as shipped: can't be timed
        ShippingSpeed s = OrdersInsightsCalc.shipping(List.of(fast, ok, slow, recordedLate), 2);
        assertEquals(4, s.getShippedTotal());
        assertEquals(3, s.getMeasured());
        assertEquals(List.of(1, 1, 0, 1), s.getDistribution());
        assertEquals(new BigDecimal("34.3"), s.getAvgHoursToShip());
        assertEquals(new BigDecimal("20.0"), s.getMedianHoursToShip());
        assertEquals(new BigDecimal("66.7"), s.getOnTimePct());
        assertEquals(1, s.getSlowest().size());
        assertEquals(new BigDecimal("2.0"), s.getAvgDaysToDeliver());
    }

    @Test
    void shippingWithNothingMeasured() {
        ShippingSpeed s = OrdersInsightsCalc.shipping(List.of(order("a", TODAY.atTime(9, 0), OrderStatus.PENDING)), 2);
        assertEquals(0, s.getMeasured());
        assertNull(s.getAvgHoursToShip());
        assertNull(s.getOnTimePct());
    }

    @Test
    void shippedBeforeOrderDateIsIgnored() {
        LocalDateTime t = TODAY.atTime(12, 0);
        SalesOrder odd = order("a", t, OrderStatus.PENDING);
        odd.getStatusHistory().add(new OrderStatusChange(OrderStatus.SHIPPED, t.minusDays(1), null));
        odd.setStatus(OrderStatus.SHIPPED);
        ShippingSpeed s = OrdersInsightsCalc.shipping(List.of(odd), 2);
        assertEquals(1, s.getShippedTotal());
        assertEquals(0, s.getMeasured());
    }

    @Test
    void returnsBreakdown() {
        LocalDateTime t = TODAY.minusDays(3).atTime(10, 0);
        SalesOrder a1 = shippedAfter("a", t, 2);
        SalesOrder a2 = shippedAfter("a", t, 2);
        a2.setStatus(OrderStatus.REFUNDED);
        a2.setReturnReason(ReturnReason.NOT_AS_DESCRIBED);
        OrderRefund r = new OrderRefund();
        r.setType(RefundType.FULL);
        r.setAmount(new BigDecimal("30"));
        r.setItemReturned(true);
        r.setQtyReturned(1);
        r.setQtyRestocked(0);
        r.setQtyWrittenOff(1);
        r.setReturnShippingCost(new BigDecimal("6"));
        r.setEbayFeeCredit(new BigDecimal("3.5"));
        a2.setRefund(r);
        SalesOrder b1 = shippedAfter("b", t, 2);
        SalesOrder open = shippedAfter("b", t, 2);
        open.setStatus(OrderStatus.RETURN_REQUESTED);
        open.setReturnReason(ReturnReason.CHANGED_MIND);
        open.setReturnRequestedAt(TODAY.minusDays(2).atStartOfDay());
        open.setReturnTrackingNumber("RT1");
        List<SalesOrder> all = List.of(a1, a2, b1, open);

        Returns ret = OrdersInsightsCalc.returns(all, all, TODAY);
        assertEquals(4, ret.getShipped());
        assertEquals(2, ret.getReturned());
        assertEquals(new BigDecimal("50.0"), ret.getReturnRate());
        assertEquals(new BigDecimal("32.50"), ret.getRefundCost());
        assertEquals(1, ret.getWrittenOffUnits());
        assertEquals(2, ret.getReasons().size());
        assertTrue(ret.getReasons().stream().anyMatch(x -> x.getReason().equals("NOT_AS_DESCRIBED") && x.isSellerPays()));
        assertEquals(2, ret.getByItem().size());
        assertEquals("Not as described", ret.getByItem().stream().filter(i -> i.getItemId().equals("a")).findFirst().get().getTopReason());
        assertEquals(1, ret.getOpen().size());
        assertEquals(2, ret.getOpen().get(0).getDaysOpen());
    }

    @Test
    void returnsWithNothingShipped() {
        Returns ret = OrdersInsightsCalc.returns(List.of(), List.of(order("a", TODAY.atTime(9, 0), OrderStatus.PENDING)), TODAY);
        assertNull(ret.getReturnRate());
        assertTrue(ret.getReasons().isEmpty());
        assertEquals(new BigDecimal("0.00"), ret.getRefundCost());
    }

    @Test
    void heatmapFindsBestDayAndHours() {
        LocalDateTime friday8pm = TODAY.atTime(20, 15);
        List<SalesOrder> orders = List.of(order("a", friday8pm, OrderStatus.PENDING), order("a", friday8pm.plusHours(1), OrderStatus.PENDING),
                order("a", TODAY.minusDays(2).atTime(9, 30), OrderStatus.PENDING));
        Heatmap h = OrdersInsightsCalc.heatmap(orders);
        assertEquals(3, h.getTotal());
        assertEquals(4, h.getBestDay()); // Friday (Monday = 0)
        assertTrue(h.isHoursKnown());
        assertEquals(19, h.getBestHourStart()); // 19-21 window holds 20:00 and 21:00
        assertEquals(1, h.getMax());
        assertEquals(new BigDecimal("22.00"), h.getProfitByDay()[4]);
    }

    @Test
    void heatmapWithoutTimesHidesHours() {
        List<SalesOrder> orders = List.of(order("a", TODAY.atStartOfDay(), OrderStatus.PENDING), order("a", TODAY.minusDays(1).atStartOfDay(), OrderStatus.PENDING));
        Heatmap h = OrdersInsightsCalc.heatmap(orders);
        assertFalse(h.isHoursKnown());
        assertNull(h.getBestHourStart());
        Heatmap empty = OrdersInsightsCalc.heatmap(List.of());
        assertNull(empty.getBestDay());
        assertEquals(0, empty.getTotal());
    }
}
