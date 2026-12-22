package org.example.Service.dashboard;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure calculations behind the stock dashboard (no database), so every rule can be unit tested. */
public final class DashboardMath {

    private DashboardMath() {
    }

    // ── ABC (80/20) ──

    public enum Abc { A, B, C }

    /** Items making the first 80% of profit are A, the next 15% B, the rest (and anything not profitable) C. */
    public static final double A_SHARE = 0.80;
    public static final double B_SHARE = 0.95;

    public static Map<String, Abc> abc(Map<String, BigDecimal> profitByItem) {
        Map<String, Abc> out = new LinkedHashMap<>();
        BigDecimal total = profitByItem.values().stream()
                .filter(p -> p != null && p.signum() > 0)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Map.Entry<String, BigDecimal>> ranked = new ArrayList<>(profitByItem.entrySet());
        ranked.sort(Map.Entry.<String, BigDecimal>comparingByValue(Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Map.Entry::getKey));
        BigDecimal before = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> e : ranked) {
            BigDecimal p = e.getValue();
            if (p == null || p.signum() <= 0 || total.signum() <= 0) {
                out.put(e.getKey(), Abc.C);
                continue;
            }
            // Class by where the item STARTS in the cumulative share, so the item that crosses 80% is still A.
            double startShare = before.divide(total, 6, RoundingMode.HALF_UP).doubleValue();
            out.put(e.getKey(), startShare < A_SHARE ? Abc.A : startShare < B_SHARE ? Abc.B : Abc.C);
            before = before.add(p);
        }
        return out;
    }

    // ── stock aging ──

    public record Band(String label, int minDays, Integer maxDays) {
    }

    public static final List<Band> AGE_BANDS = List.of(
            new Band("0–30 days", 0, 30),
            new Band("31–60 days", 31, 60),
            new Band("61–90 days", 61, 90),
            new Band("91–180 days", 91, 180),
            new Band("Over 180 days", 181, null));

    /** Units on the shelf longer than this are "slow stock". */
    public static final int SLOW_DAYS = 90;

    public static int bandIndex(long ageDays) {
        long age = Math.max(0, ageDays);
        for (int i = 0; i < AGE_BANDS.size(); i++) {
            Band b = AGE_BANDS.get(i);
            if (age >= b.minDays() && (b.maxDays() == null || age <= b.maxDays())) {
                return i;
            }
        }
        return AGE_BANDS.size() - 1;
    }

    // ── time buckets for the sales chart ──

    public enum Granularity { DAY, WEEK, MONTH }

    public record Bucket(LocalDate start, LocalDate end) {
        public boolean contains(LocalDate d) {
            return !d.isBefore(start) && !d.isAfter(end);
        }
    }

    /** Daily up to a month, weekly up to ~4 months, monthly beyond. */
    public static Granularity granularity(long days) {
        if (days <= 31) {
            return Granularity.DAY;
        }
        return days <= 120 ? Granularity.WEEK : Granularity.MONTH;
    }

    public static List<Bucket> buckets(LocalDate from, LocalDate to, Granularity g) {
        List<Bucket> out = new ArrayList<>();
        LocalDate start = from;
        while (!start.isAfter(to)) {
            LocalDate end = switch (g) {
                case DAY -> start;
                case WEEK -> start.plusDays(6);
                case MONTH -> start.withDayOfMonth(start.lengthOfMonth());
            };
            if (end.isAfter(to)) {
                end = to;
            }
            out.add(new Bucket(start, end));
            start = end.plusDays(1);
        }
        return out;
    }

    // ── ratios (null when they can't be worked out) ──

    /** Turnover per year: cost of goods sold in the period / average stock value, scaled to 365 days. */
    public static BigDecimal annualTurnover(BigDecimal cogs, BigDecimal avgStock, long days) {
        if (avgStock == null || avgStock.signum() <= 0 || cogs == null || days <= 0) {
            return null;
        }
        return cogs.divide(avgStock, 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(365.0 / days)).setScale(1, RoundingMode.HALF_UP);
    }

    /** How many days the average stock lasts at the period's selling pace (in cost terms). */
    public static Integer daysOfInventory(BigDecimal cogs, BigDecimal avgStock, long days) {
        if (avgStock == null || cogs == null || cogs.signum() <= 0 || days <= 0) {
            return null;
        }
        BigDecimal perDay = cogs.divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP);
        return avgStock.divide(perDay, 0, RoundingMode.HALF_UP).min(BigDecimal.valueOf(9999)).intValue();
    }

    /** Gross profit earned per 1 unit of money held in stock, in the period. */
    public static BigDecimal gmroi(BigDecimal grossProfit, BigDecimal avgStock) {
        if (avgStock == null || avgStock.signum() <= 0 || grossProfit == null) {
            return null;
        }
        return grossProfit.divide(avgStock, 2, RoundingMode.HALF_UP);
    }

    /** Share of what was available that sold: sold / (sold + left at the end), in percent. */
    public static Integer sellThrough(int unitsSold, int unitsLeft) {
        int available = Math.max(0, unitsSold) + Math.max(0, unitsLeft);
        if (available == 0) {
            return null;
        }
        return (int) Math.round(Math.max(0, unitsSold) * 100.0 / available);
    }

    /** Change from previous to current, in percent; null when there's nothing to compare with. */
    public static BigDecimal changePct(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null || previous.signum() == 0) {
            return null;
        }
        return current.subtract(previous).multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 1, RoundingMode.HALF_UP);
    }

    public static long days(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    // ── phase 2 ──

    /** Median of the values (nulls ignored); null when there are none. */
    public static BigDecimal median(List<BigDecimal> values) {
        List<BigDecimal> v = values.stream().filter(java.util.Objects::nonNull).sorted().toList();
        if (v.isEmpty()) {
            return null;
        }
        int n = v.size();
        return n % 2 == 1 ? v.get(n / 2)
                : v.get(n / 2 - 1).add(v.get(n / 2)).divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);
    }

    public enum Quadrant { STAR, VOLUME, NICHE, PROBLEM }

    /** Fast = at or above the median pace; high margin = at or above the median margin. No margin counts as low. */
    public static Quadrant quadrant(BigDecimal pace, BigDecimal margin, BigDecimal paceSplit, BigDecimal marginSplit) {
        boolean fast = pace != null && paceSplit != null && pace.compareTo(paceSplit) >= 0;
        boolean high = margin != null && marginSplit != null && margin.compareTo(marginSplit) >= 0;
        if (fast) {
            return high ? Quadrant.STAR : Quadrant.VOLUME;
        }
        return high ? Quadrant.NICHE : Quadrant.PROBLEM;
    }

    /** A cost change of at least this much (percent) counts as a real move. */
    public static final BigDecimal COST_MOVE_PCT = BigDecimal.valueOf(5);

    public static String costDirection(BigDecimal previous, BigDecimal latest) {
        BigDecimal pct = changePct(latest, previous);
        if (pct == null) {
            return "FLAT";
        }
        if (pct.compareTo(COST_MOVE_PCT) >= 0) {
            return "UP";
        }
        return pct.compareTo(COST_MOVE_PCT.negate()) <= 0 ? "DOWN" : "FLAT";
    }

    /** Short, plain flags for a supplier; "Reliable" only with enough history and no problems. */
    public static List<String> supplierFlags(Integer onTimePct, BigDecimal damagedPct, BigDecimal missingPct,
                                             int lateNow, int received) {
        List<String> flags = new ArrayList<>();
        if (lateNow > 0) {
            flags.add(lateNow + " late now");
        }
        if (onTimePct != null && onTimePct < 70) {
            flags.add("Often late");
        }
        if (damagedPct != null && damagedPct.compareTo(BigDecimal.valueOf(5)) >= 0) {
            flags.add("High damage");
        }
        if (missingPct != null && missingPct.compareTo(BigDecimal.valueOf(3)) >= 0) {
            flags.add("Units go missing");
        }
        if (flags.isEmpty() && received >= 2) {
            flags.add("Reliable");
        }
        return flags;
    }

    // ── phase 3: client health score ──

    /** What the score is based on (all for one client and period). */
    public record HealthInput(int itemCount, BigDecimal revenue, BigDecimal profit, BigDecimal margin,
                              BigDecimal previousProfit, int orderNow, int waitingUnits, int latePurchases,
                              BigDecimal stockValue, BigDecimal slowStockValue, int lossOrders, boolean hasDropshipping) {
        /** Stock only (no dropshipping products or orders). */
        public HealthInput(int itemCount, BigDecimal revenue, BigDecimal profit, BigDecimal margin, BigDecimal previousProfit,
                           int orderNow, int waitingUnits, int latePurchases, BigDecimal stockValue, BigDecimal slowStockValue, int lossOrders) {
            this(itemCount, revenue, profit, margin, previousProfit, orderNow, waitingUnits, latePurchases, stockValue, slowStockValue,
                    lossOrders, false);
        }
    }

    public record Health(Integer score, String grade, List<String> reasons) {
    }

    public static final int HEALTHY_FROM = 80;
    public static final int ATTENTION_FROM = 60;

    /**
     * 0-100, starting at 100 and taking points off for each problem, so the reasons always explain the number.
     * Grades: HEALTHY (80+), ATTENTION (60-79), AT_RISK (below 60), NOT_STARTED (no stock items and no dropshipping
     * yet, no score). Revenue, profit, margin and loss orders cover stock and dropshipping together.
     */
    /** Said instead of the profit reasons to a team member whose role hides profit. */
    public static final String PROFIT_REASON_HIDDEN = "Profit needs a look (ask your VA)";

    public static Health health(HealthInput in) {
        if (in.itemCount() <= 0 && !in.hasDropshipping()) {
            return new Health(null, "NOT_STARTED", List.of("No stock items or dropshipping orders yet"));
        }
        List<Map.Entry<Integer, String>> hits = new ArrayList<>();
        // The score is the same for everyone; a team member who can't see profit isn't told how the profit looks.
        boolean profitHidden = org.example.config.access.HiddenFieldsModule.hiddenFromCaller(org.example.config.access.Perm.SEE_PROFIT);
        java.util.function.UnaryOperator<String> profitReason = s -> profitHidden ? PROFIT_REASON_HIDDEN : s;
        BigDecimal revenue = in.revenue() == null ? BigDecimal.ZERO : in.revenue();
        BigDecimal stock = in.stockValue() == null ? BigDecimal.ZERO : in.stockValue();

        if (in.orderNow() > 0) {
            hits.add(Map.entry(Math.min(30, in.orderNow() * 10), in.orderNow() + " item(s) about to run out"));
        }
        if (in.waitingUnits() > 0) {
            hits.add(Map.entry(10, in.waitingUnits() + " unit(s) sold but waiting for stock"));
        }
        if (in.latePurchases() > 0) {
            hits.add(Map.entry(Math.min(15, in.latePurchases() * 5), in.latePurchases() + " late purchase(s)"));
        }
        if (stock.signum() > 0 && in.slowStockValue() != null && in.slowStockValue().signum() > 0) {
            double share = in.slowStockValue().doubleValue() / stock.doubleValue() * 100;
            int points = (int) Math.min(20, Math.round(share * 0.4));
            if (points > 0) {
                hits.add(Map.entry(points, Math.round(share) + "% of stock unsold for 90+ days"));
            }
        }
        if (revenue.signum() <= 0) {
            if (stock.signum() > 0 || in.hasDropshipping()) {
                hits.add(Map.entry(15, "No sales in this period"));
            }
        } else if (in.margin() != null) {
            double m = in.margin().doubleValue();
            if (m < 0) {
                hits.add(Map.entry(20, profitReason.apply("Losing money overall")));
            } else if (m < 10) {
                hits.add(Map.entry(10, profitReason.apply("Thin margin (" + Math.round(m) + "%)")));
            } else if (m < 20) {
                hits.add(Map.entry(5, profitReason.apply("Margin below 20%")));
            }
        }
        if (in.lossOrders() > 0 && (in.margin() == null || in.margin().signum() >= 0)) {
            hits.add(Map.entry(5, profitReason.apply(in.lossOrders() + " order(s) sold at a loss")));
        }
        BigDecimal change = changePct(in.profit(), in.previousProfit());
        if (change != null && change.compareTo(BigDecimal.valueOf(-20)) <= 0) {
            hits.add(Map.entry(10, profitReason.apply("Profit down " + change.abs().setScale(0, RoundingMode.HALF_UP) + "% vs the previous period")));
        }

        int score = 100 - hits.stream().mapToInt(Map.Entry::getKey).sum();
        score = Math.max(0, Math.min(100, score));
        String grade = score >= HEALTHY_FROM ? "HEALTHY" : score >= ATTENTION_FROM ? "ATTENTION" : "AT_RISK";
        List<String> reasons = hits.stream()
                .sorted(Map.Entry.<Integer, String>comparingByKey().reversed())
                .map(Map.Entry::getValue).distinct().limit(4).toList();
        if (reasons.isEmpty()) {
            reasons = List.of("Selling well with no problems found");
        }
        return new Health(score, grade, reasons);
    }

    /** part / whole as a percent with one decimal; null when whole is 0. */
    public static BigDecimal pct(long part, long whole) {
        if (whole <= 0) {
            return null;
        }
        return BigDecimal.valueOf(part * 100.0 / whole).setScale(1, RoundingMode.HALF_UP);
    }
}
