package org.example.Service.dashboard;

import org.example.bean.response.ClientDetailView.RoiMonth;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The client's return on their money. The client (eBay account owner) pays for the stock and the supplier orders,
 * so every cost the profit formulas count is money the client put in. The VA takes their agreed share of a profit;
 * a loss stays with the client.
 *
 * <pre>
 *   ROI          = profit ÷ all costs (eBay fees included)
 *   client ROI   = (profit − VA share) ÷ all costs
 * </pre>
 *
 * Percents have one decimal; null when nothing was spent.
 */
public final class ClientRoiCalc {

    /** Months in the trend. */
    public static final int MONTHS = 12;

    private ClientRoiCalc() {
    }

    /** The VA's share of a profit (0 for a loss or nothing), rounded to cents like the rest of the page. */
    public static BigDecimal vaShare(BigDecimal profit, int vaSharePct) {
        if (profit == null || profit.signum() <= 0 || vaSharePct <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return profit.multiply(BigDecimal.valueOf(Math.min(100, vaSharePct))).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    /** What the client keeps: the profit minus the VA's share, or the whole loss. */
    public static BigDecimal clientProfit(BigDecimal profit, int vaSharePct) {
        BigDecimal p = profit == null ? BigDecimal.ZERO : profit;
        return p.subtract(vaShare(p, vaSharePct)).setScale(2, RoundingMode.HALF_UP);
    }

    /** ROI percent, one decimal; null when nothing was spent. */
    public static BigDecimal roi(BigDecimal profit, BigDecimal cost) {
        if (cost == null || cost.signum() <= 0 || profit == null) {
            return null;
        }
        return profit.multiply(BigDecimal.valueOf(100)).divide(cost, 1, RoundingMode.HALF_UP);
    }

    /** Collects profit and costs per calendar month. */
    public static final class Months {
        private final Map<YearMonth, BigDecimal[]> byMonth = new TreeMap<>();
        private final Map<YearMonth, Integer> orders = new TreeMap<>();
        private final java.util.Set<YearMonth> estimated = new java.util.HashSet<>();

        /** profit, cost of one order on that day; counted = it is a real order (not cancelled). */
        public void add(LocalDate day, BigDecimal profit, BigDecimal cost, boolean counted, boolean estimate) {
            if (day == null) {
                return;
            }
            YearMonth m = YearMonth.from(day);
            BigDecimal[] a = byMonth.computeIfAbsent(m, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            a[0] = a[0].add(profit == null ? BigDecimal.ZERO : profit);
            a[1] = a[1].add(cost == null ? BigDecimal.ZERO : cost.max(BigDecimal.ZERO));
            if (counted) {
                orders.merge(m, 1, Integer::sum);
            }
            if (estimate) {
                estimated.add(m);
            }
        }

        /**
         * One row per month from {@code MONTHS - 1} months before {@code to}'s month up to it, empty months included.
         * The last month is partial when {@code to} isn't its last day.
         */
        public List<RoiMonth> rows(LocalDate to, int vaSharePct) {
            YearMonth last = YearMonth.from(to);
            List<RoiMonth> out = new ArrayList<>();
            for (int i = MONTHS - 1; i >= 0; i--) {
                YearMonth m = last.minusMonths(i);
                BigDecimal[] a = byMonth.getOrDefault(m, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                BigDecimal profit = a[0].setScale(2, RoundingMode.HALF_UP);
                BigDecimal cost = a[1].setScale(2, RoundingMode.HALF_UP);
                BigDecimal client = clientProfit(profit, vaSharePct);
                RoiMonth r = new RoiMonth();
                r.setMonth(m.atDay(1));
                r.setOrders(orders.getOrDefault(m, 0));
                r.setProfit(profit);
                r.setCost(cost);
                r.setClientProfit(client);
                r.setRoi(roi(profit, cost));
                r.setClientRoi(roi(client, cost));
                r.setPartial(m.equals(last) && to.isBefore(m.atEndOfMonth()));
                r.setEstimated(estimated.contains(m));
                out.add(r);
            }
            return out;
        }
    }

    /** First day of the trend that ends with {@code to}'s month. */
    public static LocalDate trendStart(LocalDate to) {
        return YearMonth.from(to).minusMonths(MONTHS - 1L).atDay(1);
    }
}
