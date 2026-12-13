package org.example.Service.dashboard;

import org.example.bean.response.OrdersDashboardView.Buyers;
import org.example.bean.response.OrdersDashboardView.GoalView;
import org.example.bean.response.OrdersDashboardView.MonthView;
import org.example.entity.OrderGoal;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrdersGoalCalcTest {

    private static SalesOrder order(LocalDate d, String profit, String buyer) {
        SalesOrder o = new SalesOrder();
        o.setQuantity(1);
        o.setSalePrice(new BigDecimal("30"));
        o.setEbayFees(new BigDecimal("4"));
        o.setShippingCost(new BigDecimal("5"));
        o.setCostOfGoods(new BigDecimal("10"));
        o.setNetProfit(new BigDecimal(profit));
        o.setStatus(OrderStatus.DELIVERED);
        o.setOrderDate(d.atTime(12, 0));
        o.setBuyerName(buyer);
        return o;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void monthPaceProjection() {
        LocalDate today = LocalDate.of(2026, 11, 10); // 10 of 30 days
        List<SalesOrder> orders = List.of(order(today, "10", null), order(today.minusDays(5), "10", null),
                order(LocalDate.of(2026, 10, 5), "50", null), order(LocalDate.of(2026, 10, 20), "50", null));
        MonthView m = OrdersGoalCalc.month(orders, today);
        assertEquals(30, m.getDaysInMonth());
        assertEquals(10, m.getDaysElapsed());
        assertEquals(bd("20.00"), m.getProfitSoFar());
        assertEquals(2, m.getOrdersSoFar());
        assertEquals("PACE", m.getProjectionMethod());
        assertEquals(bd("60.00"), m.getProjectedProfit()); // 20 + 2/day × 20 days
        assertEquals(6, m.getProjectedOrders());
        assertEquals(bd("100.00"), m.getLastMonthProfit());
        assertEquals(bd("50.00"), m.getLastMonthSameDayProfit());
    }

    @Test
    void earlyMonthBlendsWithHistory() {
        LocalDate today = LocalDate.of(2026, 11, 1); // day 1
        List<SalesOrder> history = new ArrayList<>();
        for (int i = 1; i <= 28; i++) {
            history.add(order(today.minusDays(i), "7", null)); // 7/day before the month
        }
        MonthView m = OrdersGoalCalc.month(history, today);
        assertTrue(m.isEarly());
        assertEquals("BLENDED", m.getProjectionMethod());
        // pace = 0 × 1/7 + 7 × 6/7 = 6/day, 29 days left
        assertEquals(bd("174.00"), m.getProjectedProfit());
    }

    @Test
    void earlyMonthWithNothingAtAll() {
        MonthView m = OrdersGoalCalc.month(List.of(), LocalDate.of(2026, 11, 2));
        assertEquals("NONE", m.getProjectionMethod());
        assertEquals(bd("0.00"), m.getProjectedProfit());
    }

    @Test
    void goalStatuses() {
        LocalDate today = LocalDate.of(2026, 11, 15);
        MonthView m = OrdersGoalCalc.month(List.of(order(today, "100", null)), today);
        OrderGoal g = new OrderGoal();
        g.setMonthlyProfitTarget(bd("300"));
        GoalView v = OrdersGoalCalc.goal(g, m);
        assertTrue(v.isSet());
        assertEquals(bd("33.3"), v.getProfitPct());
        assertEquals(bd("150.00"), v.getExpectedByNow());
        assertEquals("BEHIND", v.getStatus()); // projected 200 < 285
        assertEquals(bd("12.50"), v.getNeededPerDay()); // 200 over 16 days

        g.setMonthlyProfitTarget(bd("80"));
        assertEquals("ACHIEVED", OrdersGoalCalc.goal(g, m).getStatus());
        g.setMonthlyProfitTarget(bd("180"));
        assertEquals("AHEAD", OrdersGoalCalc.goal(g, m).getStatus()); // 100 ≥ 90 × 1.1
        g.setMonthlyProfitTarget(bd("205"));
        assertEquals("ON_TRACK", OrdersGoalCalc.goal(g, m).getStatus()); // projected 200 ≥ 194.75
    }

    @Test
    void ordersOnlyGoalAndNoGoal() {
        LocalDate today = LocalDate.of(2026, 11, 15);
        MonthView m = OrdersGoalCalc.month(List.of(order(today, "1", null), order(today, "1", null)), today);
        OrderGoal g = new OrderGoal();
        g.setMonthlyOrdersTarget(10);
        GoalView v = OrdersGoalCalc.goal(g, m);
        assertEquals(bd("20.0"), v.getOrdersPct());
        assertNull(v.getProfitTarget());
        assertEquals("BEHIND", v.getStatus());
        assertFalse(OrdersGoalCalc.goal(null, m).isSet());
        assertEquals("NOT_SET", OrdersGoalCalc.goal(new OrderGoal(), m).getStatus());
    }

    @Test
    void buyersMatchedByNameIgnoringCaseAndSpaces() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        SalesOrder old = order(LocalDate.of(2026, 9, 1), "5", "Jane  Smith");
        SalesOrder a = order(LocalDate.of(2026, 11, 3), "5", "jane smith");
        SalesOrder b = order(LocalDate.of(2026, 11, 4), "5", "Bob");
        SalesOrder c = order(LocalDate.of(2026, 11, 5), "5", "  ");
        SalesOrder cancelled = order(LocalDate.of(2026, 11, 6), "5", "Bob");
        cancelled.setStatus(OrderStatus.CANCELLED);
        List<SalesOrder> all = List.of(old, a, b, c, cancelled);
        List<SalesOrder> current = List.of(a, b, c, cancelled);
        Buyers r = OrdersGoalCalc.buyers(all, current, from);
        assertEquals(2, r.getBuyers());
        assertEquals(1, r.getRepeatBuyers());
        assertEquals(bd("50.0"), r.getRepeatRate());
        assertEquals(1, r.getNewBuyers()); // Bob
        assertEquals(1, r.getUnnamedOrders());
        assertEquals(3, r.getOrdersInPeriod());
        assertEquals(bd("50.0"), r.getRepeatOrderShare());
        assertEquals(1, r.getTop().size());
        assertEquals("jane smith", r.getTop().get(0).getName());
        assertEquals(2, r.getTop().get(0).getOrdersAllTime());
    }

    @Test
    void buyersWithNoNames() {
        Buyers r = OrdersGoalCalc.buyers(List.of(), List.of(order(LocalDate.of(2026, 11, 3), "1", null)), LocalDate.of(2026, 11, 1));
        assertEquals(0, r.getBuyers());
        assertNull(r.getRepeatRate());
        assertNull(r.getRepeatOrderShare());
    }
}
