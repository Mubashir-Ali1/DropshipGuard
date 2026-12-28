package org.example.Service.dashboard;

import org.example.bean.response.OrdersDashboardView.BuyerRow;
import org.example.bean.response.OrdersDashboardView.Buyers;
import org.example.bean.response.OrdersDashboardView.GoalView;
import org.example.bean.response.OrdersDashboardView.MonthView;
import org.example.config.access.HiddenFieldsModule;
import org.example.config.access.Perm;
import org.example.entity.OrderGoal;
import org.example.entity.SalesOrder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Phase 3 maths: this month so far, the month-end forecast, the monthly goal and repeat buyers. Pure; unit-tested. */
public final class OrdersGoalCalc {

    /** Until this many days into the month, the forecast leans on the last 28 days too. */
    static final int EARLY_DAYS = 7;
    static final int HISTORY_DAYS = 28;
    static final int TOP_BUYERS = 6;
    /** Projection within this share of the target still counts as on track. */
    static final BigDecimal ON_TRACK_SHARE = new BigDecimal("0.95");
    /** Ahead when profit so far beats the even-pace line by this much. */
    static final BigDecimal AHEAD_SHARE = new BigDecimal("1.10");

    private OrdersGoalCalc() {
    }

    // ================================================================ this month & forecast

    /** @param sameCurrency every order of the client in its currency (any date) */
    public static MonthView month(List<SalesOrder> sameCurrency, LocalDate today) {
        MonthView m = new MonthView();
        LocalDate start = today.withDayOfMonth(1);
        m.setMonthStart(start);
        m.setMonthEnd(today.withDayOfMonth(today.lengthOfMonth()));
        m.setDaysInMonth(today.lengthOfMonth());
        m.setDaysElapsed(today.getDayOfMonth());

        BigDecimal profit = BigDecimal.ZERO, earning = BigDecimal.ZERO;
        int orders = 0;
        for (SalesOrder o : sameCurrency) {
            if (OrdersDashboardCalc.in(o, start, today)) {
                // A cancelled order's kept loss counts too (its profit is minus that loss).
                profit = profit.add(OrdersDashboardCalc.profit(o));
                if (OrdersDashboardCalc.counted(o)) {
                    earning = earning.add(OrdersDashboardCalc.earning(o));
                    orders++;
                }
            }
        }
        m.setProfitSoFar(OrdersDashboardCalc.money(profit));
        m.setEarningSoFar(OrdersDashboardCalc.money(earning));
        m.setOrdersSoFar(orders);

        LocalDate lastStart = start.minusMonths(1);
        LocalDate lastEnd = start.minusDays(1);
        LocalDate lastSameDay = lastStart.withDayOfMonth(Math.min(today.getDayOfMonth(), lastStart.lengthOfMonth()));
        BigDecimal lastProfit = BigDecimal.ZERO, lastSame = BigDecimal.ZERO;
        int lastOrders = 0;
        for (SalesOrder o : sameCurrency) {
            if (OrdersDashboardCalc.in(o, lastStart, lastEnd)) {
                lastProfit = lastProfit.add(OrdersDashboardCalc.profit(o));
                if (OrdersDashboardCalc.counted(o)) {
                    lastOrders++;
                }
            }
            if (OrdersDashboardCalc.in(o, lastStart, lastSameDay)) {
                lastSame = lastSame.add(OrdersDashboardCalc.profit(o));
            }
        }
        m.setLastMonthProfit(OrdersDashboardCalc.money(lastProfit));
        m.setLastMonthOrders(lastOrders);
        m.setLastMonthSameDayProfit(OrdersDashboardCalc.money(lastSame));

        // Forecast: so far + daily pace × days left. Early in the month, a few days are a shaky pace, so it is
        // blended with the pace of the 28 days before the month started.
        int elapsed = m.getDaysElapsed();
        int left = m.getDaysInMonth() - elapsed;
        BigDecimal paceProfit = profit.divide(BigDecimal.valueOf(elapsed), 6, RoundingMode.HALF_UP);
        BigDecimal paceOrders = BigDecimal.valueOf(orders).divide(BigDecimal.valueOf(elapsed), 6, RoundingMode.HALF_UP);
        m.setEarly(elapsed < EARLY_DAYS);
        String method = "PACE";
        if (elapsed < EARLY_DAYS) {
            LocalDate hFrom = start.minusDays(HISTORY_DAYS), hTo = start.minusDays(1);
            BigDecimal hProfit = BigDecimal.ZERO;
            int hOrders = 0;
            for (SalesOrder o : sameCurrency) {
                if (OrdersDashboardCalc.in(o, hFrom, hTo)) {
                    hProfit = hProfit.add(OrdersDashboardCalc.profit(o));
                    if (OrdersDashboardCalc.counted(o)) {
                        hOrders++;
                    }
                }
            }
            if (hOrders > 0) {
                BigDecimal w = BigDecimal.valueOf(elapsed).divide(BigDecimal.valueOf(EARLY_DAYS), 6, RoundingMode.HALF_UP);
                BigDecimal rest = BigDecimal.ONE.subtract(w);
                BigDecimal hPaceProfit = hProfit.divide(BigDecimal.valueOf(HISTORY_DAYS), 6, RoundingMode.HALF_UP);
                BigDecimal hPaceOrders = BigDecimal.valueOf(hOrders).divide(BigDecimal.valueOf(HISTORY_DAYS), 6, RoundingMode.HALF_UP);
                paceProfit = paceProfit.multiply(w).add(hPaceProfit.multiply(rest));
                paceOrders = paceOrders.multiply(w).add(hPaceOrders.multiply(rest));
                method = "BLENDED";
            } else if (orders == 0) {
                method = "NONE";
            }
        }
        m.setProjectionMethod(method);
        m.setProjectedProfit(OrdersDashboardCalc.money(profit.add(paceProfit.multiply(BigDecimal.valueOf(left)))));
        m.setProjectedOrders(orders + paceOrders.multiply(BigDecimal.valueOf(left)).setScale(0, RoundingMode.HALF_UP).intValue());
        return m;
    }

    // ================================================================ goal

    public static GoalView goal(OrderGoal g, MonthView m) {
        GoalView v = new GoalView();
        if (g == null || (g.getMonthlyProfitTarget() == null && g.getMonthlyOrdersTarget() == null)) {
            return v;
        }
        // A team member who can't see profit follows the orders target only (none: no goal for them).
        boolean profitHidden = HiddenFieldsModule.hiddenFromCaller(Perm.SEE_PROFIT);
        if (profitHidden && g.getMonthlyOrdersTarget() == null) {
            return v;
        }
        v.setSet(true);
        v.setUpdatedDate(g.getUpdatedDate());
        v.setOrdersTarget(g.getMonthlyOrdersTarget());
        if (g.getMonthlyOrdersTarget() != null && g.getMonthlyOrdersTarget() > 0) {
            v.setOrdersPct(BigDecimal.valueOf(m.getOrdersSoFar() * 100.0 / g.getMonthlyOrdersTarget()).setScale(1, RoundingMode.HALF_UP));
        }
        BigDecimal target = g.getMonthlyProfitTarget();
        BigDecimal elapsedShare = BigDecimal.valueOf(m.getDaysElapsed()).divide(BigDecimal.valueOf(m.getDaysInMonth()), 6, RoundingMode.HALF_UP);
        if (target != null && target.signum() > 0 && !profitHidden) {
            v.setProfitTarget(target.setScale(2, RoundingMode.HALF_UP));
            v.setProfitPct(OrdersDashboardCalc.pct(m.getProfitSoFar(), target));
            v.setExpectedByNow(OrdersDashboardCalc.money(target.multiply(elapsedShare)));
            v.setProjectedPct(OrdersDashboardCalc.pct(m.getProjectedProfit().max(BigDecimal.ZERO), target));
            int daysLeft = m.getDaysInMonth() - m.getDaysElapsed() + 1;
            BigDecimal missing = target.subtract(m.getProfitSoFar());
            v.setNeededPerDay(missing.signum() <= 0 ? BigDecimal.ZERO
                    : missing.divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.HALF_UP));
            v.setStatus(status(m.getProfitSoFar(), v.getExpectedByNow(), m.getProjectedProfit(), target));
        } else {
            // Orders goal only.
            int t = g.getMonthlyOrdersTarget();
            BigDecimal soFar = BigDecimal.valueOf(m.getOrdersSoFar());
            BigDecimal tt = BigDecimal.valueOf(t);
            v.setExpectedByNow(tt.multiply(elapsedShare).setScale(1, RoundingMode.HALF_UP));
            v.setProjectedPct(OrdersDashboardCalc.pct(BigDecimal.valueOf(m.getProjectedOrders()), tt));
            v.setStatus(status(soFar, v.getExpectedByNow(), BigDecimal.valueOf(m.getProjectedOrders()), tt));
        }
        return v;
    }

    static String status(BigDecimal soFar, BigDecimal expectedByNow, BigDecimal projected, BigDecimal target) {
        if (soFar.compareTo(target) >= 0) {
            return "ACHIEVED";
        }
        if (expectedByNow.signum() > 0 && soFar.compareTo(expectedByNow.multiply(AHEAD_SHARE)) >= 0) {
            return "AHEAD";
        }
        return projected.compareTo(target.multiply(ON_TRACK_SHARE)) >= 0 ? "ON_TRACK" : "BEHIND";
    }

    // ================================================================ buyers

    /** "  Jane   SMITH " and "jane smith" are the same buyer. */
    static String key(String name) {
        if (name == null) {
            return null;
        }
        String k = name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        return k.isEmpty() ? null : k;
    }

    public static Buyers buyers(List<SalesOrder> all, List<SalesOrder> current, LocalDate periodStart) {
        Buyers b = new Buyers();
        Map<String, Integer> allTime = new HashMap<>();
        Map<String, LocalDate> first = new HashMap<>();
        for (SalesOrder o : all) {
            String k = key(o.getBuyerName());
            if (k == null || !OrdersDashboardCalc.counted(o) || o.getOrderDate() == null) {
                continue;
            }
            allTime.merge(k, 1, Integer::sum);
            first.merge(k, o.getOrderDate().toLocalDate(), (a, c) -> a.isBefore(c) ? a : c);
        }

        Map<String, BuyerRow> rows = new LinkedHashMap<>();
        Map<String, java.time.LocalDateTime> latestAt = new HashMap<>();
        for (SalesOrder o : current) {
            if (!OrdersDashboardCalc.counted(o)) {
                continue;
            }
            b.setOrdersInPeriod(b.getOrdersInPeriod() + 1);
            String k = key(o.getBuyerName());
            if (k == null) {
                b.setUnnamedOrders(b.getUnnamedOrders() + 1);
                continue;
            }
            BuyerRow r = rows.computeIfAbsent(k, x -> new BuyerRow(o.getBuyerName().trim().replaceAll("\\s+", " "), 0,
                    allTime.getOrDefault(x, 0), 0, BigDecimal.ZERO, first.get(x), null, allTime.getOrDefault(x, 0) >= 2));
            r.setOrdersInPeriod(r.getOrdersInPeriod() + 1);
            r.setUnits(r.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            r.setNetProfit(r.getNetProfit().add(OrdersDashboardCalc.profit(o)));
            if (o.getOrderDate() != null) {
                LocalDate d = o.getOrderDate().toLocalDate();
                if (r.getLastOrder() == null || d.isAfter(r.getLastOrder())) {
                    r.setLastOrder(d);
                }
                // Show the name as it was typed most recently.
                if (!latestAt.containsKey(k) || o.getOrderDate().isAfter(latestAt.get(k))) {
                    latestAt.put(k, o.getOrderDate());
                    r.setName(o.getBuyerName().trim().replaceAll("\\s+", " "));
                }
            }
        }
        b.setBuyers(rows.size());
        int repeatOrders = 0;
        for (Map.Entry<String, BuyerRow> e : rows.entrySet()) {
            BuyerRow r = e.getValue();
            r.setNetProfit(OrdersDashboardCalc.money(r.getNetProfit()));
            if (r.isRepeat()) {
                b.setRepeatBuyers(b.getRepeatBuyers() + 1);
                repeatOrders += r.getOrdersInPeriod();
            }
            if (periodStart != null && r.getFirstOrder() != null && !r.getFirstOrder().isBefore(periodStart)) {
                b.setNewBuyers(b.getNewBuyers() + 1);
            }
        }
        b.setRepeatRate(b.getBuyers() == 0 ? null
                : BigDecimal.valueOf(b.getRepeatBuyers() * 100.0 / b.getBuyers()).setScale(1, RoundingMode.HALF_UP));
        int named = b.getOrdersInPeriod() - b.getUnnamedOrders();
        b.setRepeatOrderShare(named <= 0 ? null : BigDecimal.valueOf(repeatOrders * 100.0 / named).setScale(1, RoundingMode.HALF_UP));
        List<BuyerRow> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparing(BuyerRow::getOrdersAllTime).reversed()
                .thenComparing(BuyerRow::getOrdersInPeriod, Comparator.reverseOrder())
                .thenComparing(BuyerRow::getNetProfit, Comparator.reverseOrder()));
        b.setTop(list.stream().filter(BuyerRow::isRepeat).limit(TOP_BUYERS).toList());
        return b;
    }
}
