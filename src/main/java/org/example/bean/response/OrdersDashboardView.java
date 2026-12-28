package org.example.bean.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** Stock orders dashboard for one client and period (GET /order/dashboard). Money is in {@link #currency}. */
@Data
@NoArgsConstructor
public class OrdersDashboardView {
    private String clientId;
    private String clientName;
    private String currency;
    private LocalDate from;
    private LocalDate to;
    private long days;
    private LocalDate previousFrom;
    private LocalDate previousTo;
    private LocalDateTime generatedAt;
    /** DAY, WEEK or MONTH. */
    private String granularity;

    /** The client has recorded at least one stock order (any date, any status). */
    private boolean hasAnyOrders;
    private boolean noOrdersInPeriod;
    /** Orders in the period in another currency, left out because they can't be added up. */
    private int otherCurrencyOrders;

    private Kpis current = new Kpis();
    private Kpis previous = new Kpis();
    private List<SeriesPoint> series = new ArrayList<>();
    @OnlyWith(Perm.SEE_PROFIT)
    private Waterfall waterfall = new Waterfall();
    private List<ItemRow> topItems = new ArrayList<>();
    @OnlyWith(Perm.SEE_PROFIT)
    private List<ItemRow> lossItems = new ArrayList<>();
    /** The client's ROI target, percent (Client.roiTarget, default 25). */
    private int roiTarget = 25;
    /** Items that made a profit but less ROI than the target, lowest ROI first (at most 5). */
    @OnlyWith(Perm.SEE_PROFIT)
    private List<ItemRow> lowRoiItems = new ArrayList<>();
    /** How many items are below the target in all (the list above is cut). */
    @OnlyWith(Perm.SEE_PROFIT)
    private int lowRoiCount;
    private ToShip toShip = new ToShip();
    private List<Attention> attention = new ArrayList<>();
    private BestDay bestDay;
    /** Days after which an unshipped order counts as late. */
    private int lateAfterDays;

    // ── phase 2 ──
    private ShippingSpeed shipping = new ShippingSpeed();
    private ShippingSpeed previousShipping = new ShippingSpeed();
    private Returns returns = new Returns();
    private Heatmap heatmap = new Heatmap();
    /** Parts that couldn't be worked out; the rest of the dashboard is still right. */
    private List<String> warnings = new ArrayList<>();

    // ── phase 3 ──
    /** The calendar month we're in, whatever period is selected. */
    private MonthView month = new MonthView();
    private GoalView goal = new GoalView();
    private Buyers buyers = new Buyers();

    @Data
    @NoArgsConstructor
    public static class MonthView {
        private LocalDate monthStart;
        private LocalDate monthEnd;
        private int daysInMonth;
        /** Days of the month gone, today included. */
        private int daysElapsed;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitSoFar = BigDecimal.ZERO;
        private int ordersSoFar;
        private BigDecimal earningSoFar = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal projectedProfit = BigDecimal.ZERO;
        private int projectedOrders;
        /** PACE (this month's pace), BLENDED (early in the month: mixed with the last 28 days) or NONE. */
        private String projectionMethod;
        /** Fewer than 7 days in: the projection is a rough early estimate. */
        private boolean early;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal lastMonthProfit = BigDecimal.ZERO;
        private int lastMonthOrders;
        /** Last month up to the same day of the month, for a fair "so far" comparison. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal lastMonthSameDayProfit = BigDecimal.ZERO;
    }

    @Data
    @NoArgsConstructor
    public static class GoalView {
        private boolean set;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitTarget;
        private Integer ordersTarget;
        /** % of the profit target reached so far this month. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitPct;
        private BigDecimal ordersPct;
        /** Where profit should be today to hit the target at an even pace. */
        private BigDecimal expectedByNow;
        /** % of the target the projection reaches. */
        private BigDecimal projectedPct;
        /** Profit needed per remaining day (today included) to hit the target. */
        private BigDecimal neededPerDay;
        /** NOT_SET, ACHIEVED, AHEAD, ON_TRACK or BEHIND. */
        private String status = "NOT_SET";
        private LocalDateTime updatedDate;
    }

    @Data
    @NoArgsConstructor
    public static class Buyers {
        /** Named buyers who ordered in the period. */
        private int buyers;
        /** Of those, buyers with 2+ orders in total (any date). */
        private int repeatBuyers;
        private BigDecimal repeatRate;
        /** Buyers whose first order ever is in this period. */
        private int newBuyers;
        /** % of the period's orders placed by repeat buyers. */
        private BigDecimal repeatOrderShare;
        /** Orders in the period without a buyer name (can't be matched). */
        private int unnamedOrders;
        private int ordersInPeriod;
        private List<BuyerRow> top = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BuyerRow {
        private String name;
        private int ordersInPeriod;
        private int ordersAllTime;
        private int units;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit;
        private LocalDate firstOrder;
        private LocalDate lastOrder;
        private boolean repeat;
    }

    /** How fast orders leave and arrive, worked out from the times their status was changed. */
    @Data
    @NoArgsConstructor
    public static class ShippingSpeed {
        /** Orders in the period that shipped with a usable time (status changed after the order was placed). */
        private int measured;
        /** Orders in the period that shipped at all (some were recorded as already shipped, so they can't be timed). */
        private int shippedTotal;
        private BigDecimal avgHoursToShip;
        private BigDecimal medianHoursToShip;
        /** Counts for: same day, next day, 2 days, 3+ days. */
        private List<Integer> distribution = new ArrayList<>(List.of(0, 0, 0, 0));
        /** % shipped within the late limit (on time). Null when nothing was measured. */
        private BigDecimal onTimePct;
        private int deliveredMeasured;
        private BigDecimal avgDaysToDeliver;
        /** Slowest shipments in the period, slowest first. */
        private List<SlowShipment> slowest = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SlowShipment {
        private String orderId;
        private String ebayOrderNumber;
        private String itemTitle;
        private BigDecimal hours;
    }

    @Data
    @NoArgsConstructor
    public static class Returns {
        private int shipped;
        private int returned;
        private BigDecimal returnRate;
        /** Refunds + return labels - eBay fee credits, for orders placed in the period. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal refundCost = BigDecimal.ZERO;
        private BigDecimal refundedAmount = BigDecimal.ZERO;
        private BigDecimal returnLabels = BigDecimal.ZERO;
        private BigDecimal feeCredits = BigDecimal.ZERO;
        private int restockedUnits;
        private int writtenOffUnits;
        private int partialRefunds;
        private int keptItemRefunds;
        private List<ReasonRow> reasons = new ArrayList<>();
        private List<ReturnItemRow> byItem = new ArrayList<>();
        /** Returns open right now (any date), oldest first. */
        private List<OpenReturn> open = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReasonRow {
        private String reason;
        private String label;
        private int count;
        private BigDecimal pct;
        /** On eBay the seller normally pays the return for this reason. */
        private boolean sellerPays;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReturnItemRow {
        private String itemId;
        private String itemTitle;
        private int shipped;
        private int returned;
        private BigDecimal rate;
        private String topReason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OpenReturn {
        private String orderId;
        private String ebayOrderNumber;
        private String itemTitle;
        private String reasonLabel;
        private String trackingNumber;
        private long daysOpen;
    }

    /** Orders by weekday (0 = Monday) and hour of the order time. */
    @Data
    @NoArgsConstructor
    public static class Heatmap {
        /** [7][24] order counts. */
        private int[][] orders = new int[7][24];
        /** [7][24] net profit. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal[][] profit = new BigDecimal[7][24];
        private int[] ordersByDay = new int[7];
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal[] profitByDay = new BigDecimal[7];
        private int[] ordersByHour = new int[24];
        private int total;
        /** False when most orders were recorded without a time (00:00), so hours mean nothing. */
        private boolean hoursKnown;
        private Integer bestDay;
        /** Start hour of the busiest 3-hour window. */
        private Integer bestHourStart;
        private int max;
    }

    @Data
    @NoArgsConstructor
    public static class Kpis {
        /** Orders placed in the period, cancelled ones left out (refunded ones are included). */
        private int orders;
        private int units;
        private int cancelled;
        /** What buyers paid (item + their shipping), before refunds. */
        private BigDecimal sales = BigDecimal.ZERO;
        /** Money given back to buyers. */
        private BigDecimal refunds = BigDecimal.ZERO;
        /** eBay fees after any credit eBay gave back on refunds. */
        private BigDecimal ebayFees = BigDecimal.ZERO;
        /** Seller's shipping labels, including return labels. */
        private BigDecimal shipping = BigDecimal.ZERO;
        /** Promoted listing fees charged on the orders. */
        private BigDecimal adFees = BigDecimal.ZERO;
        /** VAT owed on the sales kept. */
        private BigDecimal vat = BigDecimal.ZERO;
        /** Kept on cancelled orders: labels not voided, fees not credited. Comes off the profit. */
        private BigDecimal cancelledLoss = BigDecimal.ZERO;
        /** What the marketplace paid out: sales - fees - ad fees - shipping - refunds. */
        private BigDecimal orderEarning = BigDecimal.ZERO;
        /** Cost of the units that were sold and not put back into stock. */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal itemCost = BigDecimal.ZERO;
        /** Other charges typed on orders + the profit formula's extra costs (what the formula subtracts). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal otherCosts = BigDecimal.ZERO;
        /** Sum of each order's profit (client's formula). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit = BigDecimal.ZERO;
        /** netProfit - (orderEarning - itemCost - otherCosts): what the formula adds or takes beyond that (e.g. a left-out column). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal formulaAdjustment = BigDecimal.ZERO;
        /** Net profit as % of sales kept (sales - refunds). Null with no sales. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        /** Order earning per order. */
        private BigDecimal avgOrderValue;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitPerOrder;
        /** eBay fees (before credits) as % of sales. */
        private BigDecimal feeRate;
        private int refundedOrders;
        private int returnedOrders;
        /** Orders that left the warehouse (shipped, delivered or returned). */
        private int shippedOrders;
        /** returnedOrders / shippedOrders, in %. Null when nothing shipped. */
        private BigDecimal returnRate;
        private boolean profitEstimated;
        /** Everything the orders cost: sales kept - net profit (item cost, fees, shipping, extras). */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal roiCost = BigDecimal.ZERO;
        /** Return on investment: netProfit / roiCost, percent. Null when nothing was spent. */
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeriesPoint {
        private LocalDate start;
        private LocalDate end;
        private int orders;
        private int units;
        private BigDecimal sales;
        private BigDecimal orderEarning;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit;
        private BigDecimal refunds;
    }

    /** Where the money from sales went, in order. Each step is a positive amount taken away (or added). */
    @Data
    @NoArgsConstructor
    public static class Waterfall {
        private BigDecimal sales = BigDecimal.ZERO;
        private BigDecimal ebayFees = BigDecimal.ZERO;
        private BigDecimal adFees = BigDecimal.ZERO;
        private BigDecimal shipping = BigDecimal.ZERO;
        private BigDecimal refunds = BigDecimal.ZERO;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal itemCost = BigDecimal.ZERO;
        private BigDecimal vat = BigDecimal.ZERO;
        private BigDecimal cancelledLoss = BigDecimal.ZERO;
        /** Other charges + extra costs from the profit formula. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal otherCosts = BigDecimal.ZERO;
        /** Positive when the client's formula takes money away (e.g. client's share), negative when it adds. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal formulaAdjustment = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit = BigDecimal.ZERO;
    }

    @Data
    @NoArgsConstructor
    public static class ItemRow {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        private int orders;
        private int units;
        private BigDecimal sales = BigDecimal.ZERO;
        private BigDecimal orderEarning = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit = BigDecimal.ZERO;
        /** % of sales kept. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitPerUnit;
        /** Everything this item's orders cost (sales kept - net profit). */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal roiCost = BigDecimal.ZERO;
        /** netProfit / roiCost, percent. Null when nothing was spent. */
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        private int refunds;
        /** Loss items only: what eats the money, in plain words. */
        @OnlyWith(Perm.SEE_PROFIT)
        private String cause;
    }

    @Data
    @NoArgsConstructor
    public static class ToShip {
        private int count;
        private int units;
        private int late;
        private Integer oldestAgeDays;
        /** Oldest first, at most a handful. */
        private List<ShipRow> orders = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ShipRow {
        private String orderId;
        private String ebayOrderNumber;
        private String buyerName;
        private String itemTitle;
        private int quantity;
        private String status;
        private LocalDateTime orderDate;
        private long ageDays;
        private int waitingUnits;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Attention {
        private String key;
        /** danger, warn, violet, info or ok. */
        private String tone;
        private String title;
        private String detail;
        private int count;
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal amount;
        /** Stock orders filter to open: PENDING, RETURN_REQUESTED, WAITING, REFUNDS, LOSS or null. */
        private String filter;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BestDay {
        private LocalDate date;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal netProfit;
        private int orders;
    }
}
