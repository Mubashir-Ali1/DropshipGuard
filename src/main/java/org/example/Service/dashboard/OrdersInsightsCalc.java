package org.example.Service.dashboard;

import org.example.bean.response.OrdersDashboardView.Heatmap;
import org.example.bean.response.OrdersDashboardView.OpenReturn;
import org.example.bean.response.OrdersDashboardView.ReasonRow;
import org.example.bean.response.OrdersDashboardView.ReturnItemRow;
import org.example.bean.response.OrdersDashboardView.Returns;
import org.example.bean.response.OrdersDashboardView.ShippingSpeed;
import org.example.bean.response.OrdersDashboardView.SlowShipment;
import org.example.entity.OrderRefund;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 2 maths for the orders dashboard: shipping speed, returns and the best days / hours to sell.
 * Pure functions, unit-tested in OrdersInsightsCalcTest.
 */
public final class OrdersInsightsCalc {

    static final int SLOWEST_ROWS = 3;
    static final int RETURN_ITEMS = 5;
    /** An item needs this many shipped orders before its return rate is worth showing. */
    static final int MIN_SHIPPED_FOR_RATE = 2;
    /** More than this share of orders at exactly 00:00 means times weren't recorded. */
    static final double MIDNIGHT_SHARE_LIMIT = 0.6;

    private OrdersInsightsCalc() {
    }

    // ================================================================ shipping speed

    /** First time the order reached a shipped status, ignoring the status it was created with. */
    static LocalDateTime shippedAt(SalesOrder o) {
        return firstChange(o, true);
    }

    static LocalDateTime deliveredAt(SalesOrder o) {
        return firstChange(o, false);
    }

    private static LocalDateTime firstChange(SalesOrder o, boolean shipped) {
        List<OrderStatusChange> h = o.getStatusHistory();
        if (h == null || h.isEmpty()) {
            return null;
        }
        // An order created as Shipped / Delivered was recorded after the fact: its time says nothing about speed.
        OrderStatusChange first = h.get(0);
        if (first.getStatus() != null && (shipped ? first.getStatus().hasShipped() : first.getStatus() == OrderStatus.DELIVERED)) {
            return null;
        }
        for (OrderStatusChange c : h) {
            if (c.getStatus() == null || c.getChangedAt() == null) {
                continue;
            }
            if (shipped ? c.getStatus().hasShipped() : c.getStatus() == OrderStatus.DELIVERED) {
                return c.getChangedAt();
            }
        }
        return null;
    }

    public static ShippingSpeed shipping(List<SalesOrder> current, int lateAfterDays) {
        ShippingSpeed s = new ShippingSpeed();
        List<BigDecimal> hours = new ArrayList<>();
        List<SlowShipment> slow = new ArrayList<>();
        List<BigDecimal> deliverDays = new ArrayList<>();
        for (SalesOrder o : current) {
            if (!OrdersDashboardCalc.counted(o) || !OrdersDashboardCalc.shipped(o)) {
                continue;
            }
            s.setShippedTotal(s.getShippedTotal() + 1);
            LocalDateTime at = shippedAt(o);
            if (at == null || o.getOrderDate() == null || at.isBefore(o.getOrderDate())) {
                continue; // no usable time (or the order date was edited to after shipping)
            }
            BigDecimal h = BigDecimal.valueOf(Duration.between(o.getOrderDate(), at).toMinutes()).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
            hours.add(h);
            long days = ChronoUnit.DAYS.between(o.getOrderDate().toLocalDate(), at.toLocalDate());
            int bucket = days <= 0 ? 0 : days == 1 ? 1 : days == 2 ? 2 : 3;
            s.getDistribution().set(bucket, s.getDistribution().get(bucket) + 1);
            slow.add(new SlowShipment(o.getId(), o.getEbayOrderNumber(), o.getItemTitle(), h));
            LocalDateTime del = deliveredAt(o);
            if (del != null && !del.isBefore(at)) {
                deliverDays.add(BigDecimal.valueOf(Duration.between(at, del).toMinutes()).divide(BigDecimal.valueOf(1440), 1, RoundingMode.HALF_UP));
            }
        }
        s.setMeasured(hours.size());
        if (!hours.isEmpty()) {
            s.setAvgHoursToShip(avg(hours));
            s.setMedianHoursToShip(DashboardMath.median(hours).setScale(1, RoundingMode.HALF_UP));
            int onTime = 0;
            for (int i = 0; i < 4; i++) {
                if (i < lateAfterDays || (i == 3 && lateAfterDays > 3)) {
                    onTime += s.getDistribution().get(i);
                }
            }
            s.setOnTimePct(OrdersDashboardCalc.pct(BigDecimal.valueOf(onTime), BigDecimal.valueOf(hours.size())));
            slow.sort(Comparator.comparing(SlowShipment::getHours).reversed());
            s.setSlowest(slow.stream().filter(x -> x.getHours().compareTo(BigDecimal.valueOf(24L * lateAfterDays)) >= 0)
                    .limit(SLOWEST_ROWS).toList());
        }
        s.setDeliveredMeasured(deliverDays.size());
        if (!deliverDays.isEmpty()) {
            s.setAvgDaysToDeliver(avg(deliverDays));
        }
        return s;
    }

    // ================================================================ returns

    public static Returns returns(List<SalesOrder> all, List<SalesOrder> current, LocalDate today) {
        Returns r = new Returns();
        Map<ReturnReason, Integer> reasons = new EnumMap<>(ReturnReason.class);
        Map<String, int[]> perItem = new LinkedHashMap<>();          // shipped, returned
        Map<String, String> titles = new LinkedHashMap<>();
        Map<String, Map<ReturnReason, Integer>> itemReasons = new LinkedHashMap<>();
        for (SalesOrder o : current) {
            if (!OrdersDashboardCalc.counted(o)) {
                continue;
            }
            OrderRefund ref = o.getRefund();
            if (ref != null) {
                r.setRefundedAmount(r.getRefundedAmount().add(nz(ref.getAmount())));
                r.setReturnLabels(r.getReturnLabels().add(nz(ref.getReturnShippingCost())));
                r.setFeeCredits(r.getFeeCredits().add(nz(ref.getEbayFeeCredit())));
                r.setRestockedUnits(r.getRestockedUnits() + (ref.getQtyRestocked() == null ? 0 : ref.getQtyRestocked()));
                r.setWrittenOffUnits(r.getWrittenOffUnits() + (ref.getQtyWrittenOff() == null ? 0 : ref.getQtyWrittenOff()));
                if (ref.getType() == RefundType.PARTIAL) {
                    r.setPartialRefunds(r.getPartialRefunds() + 1);
                }
                if (!ref.isItemReturned()) {
                    r.setKeptItemRefunds(r.getKeptItemRefunds() + 1);
                }
            }
            if (!OrdersDashboardCalc.shipped(o)) {
                continue;
            }
            r.setShipped(r.getShipped() + 1);
            String key = o.getItemId() == null ? "?" : o.getItemId();
            titles.putIfAbsent(key, o.getItemTitle());
            int[] c = perItem.computeIfAbsent(key, k -> new int[2]);
            c[0]++;
            boolean returnedOrRefunded = OrdersDashboardCalc.returned(o) || ref != null;
            if (OrdersDashboardCalc.returned(o)) {
                r.setReturned(r.getReturned() + 1);
                c[1]++;
            }
            if (returnedOrRefunded) {
                ReturnReason reason = o.getReturnReason() == null ? ReturnReason.OTHER : o.getReturnReason();
                reasons.merge(reason, 1, Integer::sum);
                itemReasons.computeIfAbsent(key, k -> new EnumMap<>(ReturnReason.class)).merge(reason, 1, Integer::sum);
            }
        }
        r.setRefundedAmount(OrdersDashboardCalc.money(r.getRefundedAmount()));
        r.setReturnLabels(OrdersDashboardCalc.money(r.getReturnLabels()));
        r.setFeeCredits(OrdersDashboardCalc.money(r.getFeeCredits()));
        r.setRefundCost(OrdersDashboardCalc.money(r.getRefundedAmount().add(r.getReturnLabels()).subtract(r.getFeeCredits())));
        r.setReturnRate(r.getShipped() == 0 ? null
                : BigDecimal.valueOf(r.getReturned() * 100.0 / r.getShipped()).setScale(1, RoundingMode.HALF_UP));

        int reasonTotal = reasons.values().stream().mapToInt(Integer::intValue).sum();
        reasons.entrySet().stream()
                .sorted(Map.Entry.<ReturnReason, Integer>comparingByValue().reversed().thenComparing(e -> e.getKey().ordinal()))
                .forEach(e -> r.getReasons().add(new ReasonRow(e.getKey().name(), e.getKey().getLabel(), e.getValue(),
                        OrdersDashboardCalc.pct(BigDecimal.valueOf(e.getValue()), BigDecimal.valueOf(reasonTotal)),
                        e.getKey().isSellerPaysReturn())));

        perItem.entrySet().stream()
                .filter(e -> e.getValue()[1] > 0 && e.getValue()[0] >= MIN_SHIPPED_FOR_RATE)
                .map(e -> {
                    Map<ReturnReason, Integer> ir = itemReasons.get(e.getKey());
                    String top = ir == null ? null : ir.entrySet().stream().max(Map.Entry.comparingByValue())
                            .map(x -> x.getKey().getLabel()).orElse(null);
                    return new ReturnItemRow(e.getKey(), titles.get(e.getKey()), e.getValue()[0], e.getValue()[1],
                            BigDecimal.valueOf(e.getValue()[1] * 100.0 / e.getValue()[0]).setScale(1, RoundingMode.HALF_UP), top);
                })
                .sorted(Comparator.comparing(ReturnItemRow::getRate).reversed().thenComparing(ReturnItemRow::getReturned, Comparator.reverseOrder()))
                .limit(RETURN_ITEMS)
                .forEach(r.getByItem()::add);

        all.stream().filter(o -> o.getStatus() == OrderStatus.RETURN_REQUESTED)
                .map(o -> {
                    LocalDateTime since = o.getReturnRequestedAt() != null ? o.getReturnRequestedAt() : o.getUpdatedDate();
                    long days = since == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(since.toLocalDate(), today));
                    return new OpenReturn(o.getId(), o.getEbayOrderNumber(), o.getItemTitle(),
                            o.getReturnReason() == null ? ReturnReason.OTHER.getLabel() : o.getReturnReason().getLabel(),
                            o.getReturnTrackingNumber(), days);
                })
                .sorted(Comparator.comparingLong(OpenReturn::getDaysOpen).reversed())
                .forEach(r.getOpen()::add);
        return r;
    }

    // ================================================================ best days & hours

    public static Heatmap heatmap(List<SalesOrder> current) {
        Heatmap h = new Heatmap();
        for (int d = 0; d < 7; d++) {
            h.getProfitByDay()[d] = BigDecimal.ZERO;
            for (int hr = 0; hr < 24; hr++) {
                h.getProfit()[d][hr] = BigDecimal.ZERO;
            }
        }
        int midnight = 0;
        for (SalesOrder o : current) {
            if (!OrdersDashboardCalc.counted(o) || o.getOrderDate() == null) {
                continue;
            }
            int d = o.getOrderDate().getDayOfWeek().getValue() - 1;
            int hr = o.getOrderDate().getHour();
            if (hr == 0 && o.getOrderDate().getMinute() == 0 && o.getOrderDate().getSecond() == 0) {
                midnight++;
            }
            BigDecimal p = OrdersDashboardCalc.profit(o);
            h.getOrders()[d][hr]++;
            h.getProfit()[d][hr] = h.getProfit()[d][hr].add(p);
            h.getOrdersByDay()[d]++;
            h.getProfitByDay()[d] = h.getProfitByDay()[d].add(p);
            h.getOrdersByHour()[hr]++;
            h.setTotal(h.getTotal() + 1);
        }
        for (int d = 0; d < 7; d++) {
            h.getProfitByDay()[d] = OrdersDashboardCalc.money(h.getProfitByDay()[d]);
            for (int hr = 0; hr < 24; hr++) {
                h.getProfit()[d][hr] = OrdersDashboardCalc.money(h.getProfit()[d][hr]);
                h.setMax(Math.max(h.getMax(), h.getOrders()[d][hr]));
            }
        }
        h.setHoursKnown(h.getTotal() > 0 && midnight <= h.getTotal() * MIDNIGHT_SHARE_LIMIT);
        if (h.getTotal() > 0) {
            int best = 0;
            for (int d = 1; d < 7; d++) {
                int cmp = Integer.compare(h.getOrdersByDay()[d], h.getOrdersByDay()[best]);
                if (cmp > 0 || (cmp == 0 && h.getProfitByDay()[d].compareTo(h.getProfitByDay()[best]) > 0)) {
                    best = d;
                }
            }
            h.setBestDay(best);
            if (h.isHoursKnown()) {
                int bestStart = 0, bestSum = -1;
                for (int s = 0; s < 24; s++) {
                    int sum = h.getOrdersByHour()[s] + h.getOrdersByHour()[(s + 1) % 24] + h.getOrdersByHour()[(s + 2) % 24];
                    if (sum > bestSum) {
                        bestSum = sum;
                        bestStart = s;
                    }
                }
                h.setBestHourStart(bestStart);
            }
        }
        return h;
    }

    // ================================================================ helpers

    private static BigDecimal avg(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(values.size()), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
