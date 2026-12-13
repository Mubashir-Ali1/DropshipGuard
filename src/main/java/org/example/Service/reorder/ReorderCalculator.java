package org.example.Service.reorder;

import org.example.enums.ReorderStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Works out one item's reorder suggestion from plain numbers. No database access, so every rule
 * (and every corner case) can be unit tested.
 *
 * <pre>
 *   daily rate     = units sold in the window / days of data
 *   position       = in stock + incoming - sold while out of stock
 *   days covered   = position / daily rate
 *   reorder point  = daily rate x (lead time + safety days)
 *   target stock   = daily rate x (lead time + safety days + cover days)
 *   suggested qty  = target stock - position, rounded up to a sensible pack size
 *   order by       = today + (days covered - lead time)
 * </pre>
 */
public final class ReorderCalculator {

    /** Below this many days of data, or orders, the rate is only an estimate. */
    public static final int MIN_DATA_DAYS = 7;
    public static final int MIN_ORDERS = 3;
    /** Trend needs at least two weeks of data to compare the last week against. */
    public static final int MIN_TREND_DAYS = 14;
    public static final double TREND_UP = 1.3;
    public static final double TREND_DOWN = 0.7;
    /** Overstocked when stock covers more than this many days (or 3x the cover days, if larger). */
    public static final int OVERSTOCK_DAYS = 90;
    /** Cap on any day count shown, so a tiny sales rate doesn't produce absurd numbers. */
    public static final int MAX_DAYS = 9999;
    public static final int MAX_QTY = 1_000_000;

    private ReorderCalculator() {
    }

    public enum Trend { UP, DOWN, FLAT, NONE }

    /**
     * @param stock        units in stock now (never negative)
     * @param incoming     units on open purchases not received yet
     * @param backordered  units sold while out of stock, still waiting for stock
     * @param unitsSold    units sold in the sales window (cancelled/refunded excluded)
     * @param unitsSold7   units sold in the last 7 days
     * @param orderCount   number of orders in the sales window
     * @param dataDays     days of sales data actually available (window, or less for a new item); at least 1
     * @param windowDays   the configured sales window
     */
    public record Input(int stock, int incoming, int backordered, int unitsSold, int unitsSold7, int orderCount,
                        int dataDays, int windowDays, int leadTimeDays, int safetyDays, int coverDays,
                        boolean excluded, LocalDate today) {
    }

    public record Result(ReorderStatus status, BigDecimal dailyRate, Trend trend, Integer daysOfStockLeft,
                         Integer daysCovered, LocalDate runOutDate, LocalDate orderByDate, Integer daysUntilOrderBy,
                         int reorderPoint, int targetStock, int position, int suggestedQty, boolean lowConfidence,
                         String reason) {
    }

    public static Result calculate(Input in) {
        int stock = Math.max(0, in.stock());
        int incoming = Math.max(0, in.incoming());
        int backordered = Math.max(0, in.backordered());
        int dataDays = Math.max(1, in.dataDays());
        int lead = Math.max(1, in.leadTimeDays());
        int safety = Math.max(0, in.safetyDays());
        int cover = Math.max(1, in.coverDays());
        int unitsSold = Math.max(0, in.unitsSold());
        LocalDate today = in.today() == null ? LocalDate.now() : in.today();

        int position = stock + incoming - backordered;
        double rate = unitsSold / (double) dataDays;
        BigDecimal rateShown = BigDecimal.valueOf(rate).setScale(2, RoundingMode.HALF_UP);
        Trend trend = trend(unitsSold, Math.max(0, in.unitsSold7()), dataDays, rate);

        if (in.excluded()) {
            return new Result(ReorderStatus.EXCLUDED, rateShown, trend, null, null, null, null, null,
                    0, 0, position, 0, false, "Left out of suggestions.");
        }

        // ── no sales in the window ──
        if (rate <= 0) {
            if (position < 0) {
                // Units were sold earlier while out of stock and nothing on order covers them.
                int qty = roundUp(-position);
                return new Result(ReorderStatus.ORDER_NOW, rateShown, trend, 0, 0, today, today, 0,
                        0, 0, position, qty, false,
                        backordered + " unit(s) sold while out of stock are still waiting"
                                + (incoming > 0 ? " and only " + incoming + " are on the way" : "") + ". Order at least " + (-position) + ".");
            }
            String reason = stock == 0 && incoming == 0
                    ? "No sales in the last " + in.windowDays() + " days and nothing in stock."
                    : "No sales in the last " + in.windowDays() + " days. " + stock + " in stock"
                      + (incoming > 0 ? ", " + incoming + " incoming" : "") + ".";
            return new Result(ReorderStatus.NO_SALES, rateShown, trend, null, null, null, null, null,
                    0, 0, position, 0, false, reason);
        }

        boolean lowConfidence = dataDays < MIN_DATA_DAYS || in.orderCount() < MIN_ORDERS;
        int reorderPoint = (int) Math.ceil(rate * (lead + safety));
        int target = (int) Math.min(MAX_QTY, Math.ceil(rate * (lead + safety + cover)));
        int daysCovered = position <= 0 ? 0 : cap(Math.floor(position / rate));
        int daysOfStock = stock <= 0 ? 0 : cap(Math.floor(stock / rate));
        LocalDate runOut = today.plusDays(daysOfStock);
        int untilOrderBy = daysCovered - lead;
        LocalDate orderBy = today.plusDays(untilOrderBy);
        int shortfall = target - position;
        int suggested = shortfall > 0 ? roundUp(shortfall) : 0;

        ReorderStatus status;
        if (daysCovered <= lead) {
            status = ReorderStatus.ORDER_NOW;
        } else if (position <= reorderPoint) {
            status = ReorderStatus.ORDER_SOON;
        } else if (daysCovered > Math.max(OVERSTOCK_DAYS, cover * 3)) {
            status = ReorderStatus.OVERSTOCKED;
        } else {
            status = ReorderStatus.OK;
        }
        if (status == ReorderStatus.ORDER_NOW || status == ReorderStatus.ORDER_SOON) {
            suggested = Math.max(1, suggested);
        } else {
            suggested = 0;
        }
        // A thin history can't support "you're fine" or "you have too much"; urgent facts still stand.
        // An ORDER_SOON estimate keeps its quantity so the user can still act on it.
        if (lowConfidence && status != ReorderStatus.ORDER_NOW) {
            if (status != ReorderStatus.ORDER_SOON) {
                suggested = 0;
            }
            status = ReorderStatus.NOT_ENOUGH_DATA;
        }

        String reason = reason(status, position, stock, backordered, daysCovered, lead, untilOrderBy, dataDays,
                in.orderCount(), lowConfidence);
        return new Result(status, rateShown, trend, daysOfStock, daysCovered, runOut, orderBy, untilOrderBy,
                reorderPoint, target, position, suggested, lowConfidence, reason);
    }

    static Trend trend(int unitsSold, int unitsSold7, int dataDays, double rate) {
        if (dataDays < MIN_TREND_DAYS || unitsSold <= 0 || rate <= 0) {
            return Trend.NONE;
        }
        double ratio = (unitsSold7 / 7.0) / rate;
        if (ratio >= TREND_UP) {
            return Trend.UP;
        }
        if (ratio <= TREND_DOWN) {
            return Trend.DOWN;
        }
        return Trend.FLAT;
    }

    /** Rounds a quantity up to a size suppliers usually sell in: exact up to 10, then 5s, then 10s. */
    public static int roundUp(int qty) {
        if (qty <= 0) {
            return 0;
        }
        if (qty >= MAX_QTY) {
            return MAX_QTY; // also avoids int overflow when rounding huge numbers
        }
        int rounded;
        if (qty <= 10) {
            rounded = qty;
        } else if (qty <= 100) {
            rounded = (int) Math.ceil(qty / 5.0) * 5;
        } else {
            rounded = (int) Math.ceil(qty / 10.0) * 10;
        }
        return Math.min(MAX_QTY, rounded);
    }

    private static int cap(double days) {
        return (int) Math.min(MAX_DAYS, Math.max(0, days));
    }

    private static String reason(ReorderStatus status, int position, int stock, int backordered, int daysCovered,
                                 int lead, int untilOrderBy, int dataDays, int orders, boolean lowConfidence) {
        String thin = lowConfidence
                ? " Based on only " + dataDays + " day(s) and " + orders + " order(s) of sales, so treat it as an estimate."
                : "";
        return switch (status) {
            case ORDER_NOW -> {
                if (position <= 0) {
                    yield (backordered > 0
                            ? "Out of stock with " + backordered + " unit(s) sold and waiting."
                            : stock == 0 ? "Out of stock." : "Everything in stock is already promised to waiting orders.")
                          + " Order now." + thin;
                }
                yield "About " + daysCovered + " day(s) of stock left, but delivery takes about " + lead
                      + " day(s). You'll run out before a new order arrives." + thin;
            }
            case ORDER_SOON -> "About " + daysCovered + " day(s) of stock left. Order within "
                               + Math.max(0, untilOrderBy) + " day(s) to stay in stock.";
            case OK -> "Enough stock for about " + daysCovered + " day(s).";
            case OVERSTOCKED -> "About " + daysCovered + " day(s) of stock. Consider pausing purchases of this item.";
            case NOT_ENOUGH_DATA -> "Too little sales history to be sure (" + dataDays + " day(s), " + orders
                                    + " order(s)). Current estimate: about " + daysCovered + " day(s) of stock.";
            default -> "";
        };
    }
}
